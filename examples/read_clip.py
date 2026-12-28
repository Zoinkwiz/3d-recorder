"""Read an OSRS 3D Replay Recorder file as a local combat timeline. Python 3.9+."""

import argparse
import base64
import gzip
import json
import math
import re
import sys
import zlib
from contextlib import ExitStack
from datetime import datetime, timedelta
from io import BytesIO

FORMAT = "mccr/0.1"
PROFILE = "e4d.osrs/7"
MAX_LINE = 2 * 1024 * 1024
MAX_TOTAL = 128 * 1024 * 1024
REASONS = ("death", "drop", "level", "pet", "collection_log", "kill", "pvp_kill", "clip_key", "plugin")

# Select numeric fields explicitly. In particular, never copy a whole payload,
# an actor's original ID (which can contain a name), or a clip title.
NUMBERS = {
    "mccr.capture_start": (),
    "mccr.capture_end": (),
    "mccr.scene": ("segment",),
    "osrs.scene_loaded": ("tick",),
    "osrs.game_state": ("tick",),
    "osrs.clip_mark": ("tick", "look_back_s"),
    "osrs.vitals": ("hp", "hp_max", "prayer", "prayer_max", "energy", "special"),
    "osrs.boss_hp": ("npc_id", "hp", "max"),
    "player.near_death": ("health_remaining",),
    "player.death": (),
    "osrs.death": (),
    "osrs.hit": ("amount", "hitsplat_type", "hitsplat_remaining", "health_ratio", "health_scale"),
    "osrs.projectile": ("graphic", "start_in", "end_in"),
    "osrs.fight": ("npc_id",),
    "presence": ("npc_id", "shown_npc_id", "combat_level"),
    "osrs.npc_variant": ("npc_id", "shown_npc_id"),
    "mccr.actor_lifecycle": (),
}


class InvalidClip(ValueError):
    """A diagnostic that can be shown without quoting recording data."""


def number(value):
    if type(value) not in (int, float) or not math.isfinite(value):
        raise InvalidClip("expected a finite number")
    return value


def select(payload, keys):
    return {key: number(payload[key]) for key in keys if key in payload}


def header(row):
    if (row.get("type"), row.get("format"), row.get("game")) != ("mccr.header", FORMAT, "osrs"):
        raise InvalidClip("expected an OSRS mccr/0.1 header")
    osrs = row.get("osrs", {})
    if row.get("profile", "e4d.spatial/1") != "e4d.spatial/1" or osrs.get("profile", PROFILE) != PROFILE:
        raise InvalidClip("unsupported recording profile")
    if osrs.get("motion_xy", "") not in ("", "delta-milli", "binary-v1"):
        raise InvalidClip("unsupported motion encoding")
    result = {"type": "header", "schema": "osrs-timeline/1", **select(osrs, ("cache_revision",))}
    if "clip" in row:
        clip = row["clip"]
        reason = clip.get("reason")
        result["clip"] = {"reason": reason if reason in REASONS else "other",
                          **select(clip, ("at_s", "after_s"))}
    return result


def uint(stream):
    value = 0
    for shift in range(0, 35, 7):
        part = stream.read(1)[0]
        if (shift == 28 and part > 15) or (shift and not part):
            raise InvalidClip("invalid motion integer")
        value |= (part & 127) << shift
        if part < 128:
            return value


class Motion:
    """Binary-v1 actor dictionary. Each file starts with a new instance."""

    def __init__(self):
        self.actors = []
        self.names = set()
        self.extra = 0

    def samples(self, text):
        data = base64.b64decode(text + "=" * (-len(text) % 4), validate=True)
        if base64.b64encode(data).rstrip(b"=").decode("ascii") != text:
            raise InvalidClip("invalid motion text")
        yield from self.unpack(data, len(text) + 2)

    def unpack(self, data, encoded=0):
        stream = BytesIO(data)

        def add(a, b):
            value = a + b
            if not -(2**31) <= value < 2**31:
                raise InvalidClip("motion overflow")
            return value

        count = uint(stream)
        if count > 16_384 or count > (len(data) - stream.tell()) // 2:
            raise InvalidClip("invalid motion sample count")
        expanded = 2 + max(0, count - 1)
        for _ in range(count):
            index = uint(stream)
            if not index:
                length = uint(stream)
                if not 1 <= length <= 128 or len(self.actors) >= 65_536:
                    raise InvalidClip("invalid actor definition")
                name = stream.read(length).decode("utf-8")
                if name in self.names:
                    raise InvalidClip("repeated actor definition")
                self.names.add(name)
                self.actors.append((name, [0] * 9))
                index = len(self.actors)
            name, values = self.actors[index - 1]
            mask = stream.read(1)[0]
            if mask > 127:
                raise InvalidClip("invalid motion mask")
            for k in range(7):
                if mask & (1 << k):
                    bits = uint(stream)
                    values[k] = add(values[k], (bits >> 1) ^ -(bits & 1))
            values[7] = add(values[7], values[0])
            values[8] = add(values[8], values[1])
            sample = [name, values[7] / 1000, values[8] / 1000, *values[2:7]]
            expanded += len(json.dumps(sample, ensure_ascii=False, separators=(",", ":")).encode())
            if expanded > MAX_LINE:
                raise InvalidClip("expanded motion exceeds line limit")
            yield sample
        if stream.tell() != len(data):
            raise InvalidClip("trailing motion bytes")
        self.extra = max(0, expanded - encoded)


def json_field(stream, size):
    if not 0 < size <= MAX_LINE:
        raise InvalidClip("invalid JSON field size")
    data = stream.read(size)
    if len(data) != size or b"\n" in data or b"\r" in data:
        raise InvalidClip("invalid JSON field")
    return json.loads(data.decode("utf-8"))


class Frames:
    """E4D version 1. Only binary motion advances the template, clock and actors."""

    def __init__(self, stream):
        if stream.read(4) != b"E4D\x01":
            raise InvalidClip("unsupported E4D version")
        self.stream = stream
        self.motion = Motion()
        self.first = True
        self.template = None

    def anchor(self, body):
        size = uint(body)
        row = json_field(body, size)
        payload = row["payload"]
        if row["type"] != "osrs.motion" or payload["samples"] != [] or "boats" in payload:
            raise InvalidClip("invalid motion anchor")
        match = re.fullmatch(r"([!-~]{0,94}:r)([1-9][0-9]{0,9})", row["id"])
        if not match or any(c in match[1] for c in "\"\\<>&='"):
            raise InvalidClip("invalid motion ID")
        self.prefix, self.serial = match[1], int(match[2])
        if not re.fullmatch(r"\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.(?:\d{3}){1,3})?Z", row["ts"]):
            raise InvalidClip("invalid motion timestamp")
        seconds, _, fraction = row["ts"][:-1].partition(".")
        self.second = datetime.fromisoformat(seconds)
        self.nanos = int(fraction.ljust(9, "0"))
        elapsed = number(row["elapsed_s"])
        self.ticks = round(elapsed * 10000)
        if self.ticks / 10000 != elapsed:
            raise InvalidClip("invalid motion time")
        self.template, self.template_size = row, size

    def next(self):
        tag = self.stream.read(1)
        if not tag:
            return None, 0
        tag = tag[0]
        size = uint(self.stream)
        if not tag:
            row = json_field(self.stream, size)
            if self.first:
                if not isinstance(row.get("osrs"), dict) or "motion_xy" in row["osrs"]:
                    raise InvalidClip("invalid E4D header")
                self.first = False
            if row.get("type") == "osrs.motion" and not isinstance(row["payload"].get("samples", []), list):
                raise InvalidClip("expected absolute samples")
            return row, size
        if self.first or tag not in (1, 2, 5, 6) or not 0 < size <= MAX_LINE:
            raise InvalidClip("invalid E4D frame")
        data = self.stream.read(size)
        if len(data) != size:
            raise InvalidClip("truncated E4D frame")
        body = BytesIO(data)
        if tag & 1:
            self.anchor(body)
        else:
            serial, delta, correction = uint(body), uint(body), uint(body)
            if self.template is None or not serial:
                raise InvalidClip("invalid motion delta")
            self.serial += serial
            self.ticks += delta
            ns = delta * 100000 + ((correction >> 1) ^ -(correction & 1))
            seconds, self.nanos = divmod(self.nanos + ns, 10**9)
            self.second += timedelta(seconds=seconds)
        if self.serial >= 2**31 or not 0 <= self.ticks <= 108_000_000:
            raise InvalidClip("motion clock overflow")
        fraction = f"{self.nanos:09d}".rstrip("0")
        fraction = "." + fraction.ljust((len(fraction) + 2) // 3 * 3, "0") if fraction else ""
        payload = self.template["payload"].copy()
        row = dict(self.template, id=self.prefix + str(self.serial), elapsed_s=self.ticks / 10000,
                   ts=self.second.isoformat() + fraction + "Z", payload=payload)
        expanded = self.template_size - 2
        if tag & 4:
            length = uint(body)
            payload["boats"] = json_field(body, length)
            if not isinstance(payload["boats"], list):
                raise InvalidClip("invalid boat data")
            expanded += length + 9
        payload["samples"] = list(self.motion.unpack(body.read()))
        # Charge the repeated metadata, including changes to the decimal clock fields.
        for key in ("elapsed_s", "id", "ts"):
            expanded += len(str(row[key])) - len(str(self.template[key]))
        return row, max(size, expanded + self.motion.extra)


class Timeline:
    def __init__(self, first, positions):
        self.positions = positions
        encoding = first.get("osrs", {}).get("motion_xy")
        self.compact = encoding in ("delta-milli", "binary-v1")
        self.motion = Motion() if encoding == "binary-v1" else None
        self.aliases = {"player": "player"}
        self.xy = {}
        self.scene = 0

    def actor(self, key):
        if not isinstance(key, str) or not key or len(key) > 512:
            raise InvalidClip("invalid actor ID")
        if key not in self.aliases:
            if len(self.aliases) >= 20_000:
                raise InvalidClip("too many actors")
            self.aliases[key] = f"actor{len(self.aliases)}"
        return self.aliases[key]

    def events(self, row, line, elapsed):
        kind = row["type"]
        p = row.get("payload", {})
        if kind == "mccr.scene":
            self.scene += 1
        event = {"type": kind, "row": line, "elapsed_s": elapsed, "scene": self.scene}
        if kind in NUMBERS:
            event.update(select(p, NUMBERS[kind]))
            if kind in ("presence", "osrs.npc_variant"):
                event["actor"] = self.actor(row["user_id"])
                if p.get("kind") in ("player", "npc"):
                    event["kind"] = p["kind"]
            elif kind == "mccr.actor_lifecycle":
                event["actor"] = self.actor(p["actor_id"])
                if p.get("state") in ("left", "joined"):
                    event["state"] = p["state"]
            elif kind in ("osrs.death", "osrs.hit", "osrs.projectile"):
                for key in ("source", "target"):
                    if key in p:
                        event[key] = self.actor(p[key])
            elif kind == "player.death":
                event["target"] = "player"
            elif kind == "osrs.boss_hp":
                if "actor" in p:
                    event["actor"] = self.actor(p["actor"])
                if isinstance(p.get("shown"), bool):
                    event["shown"] = p["shown"]
            elif kind == "osrs.fight" and p.get("phase") in ("start", "end"):
                event["phase"] = p["phase"]
            yield event
        elif self.positions and kind == "player.position":
            data = p["osrs"]
            if data.get("interacting") is not None:
                event["interacting"] = self.actor(data["interacting"])
            yield {**event, "actor": self.actor(row["user_id"]), "x": number(data["world_x"]),
                   "y": number(data["world_y"]), "plane": number(p["plane"]),
                   **select(data, ("orientation", "animation", "pose_animation", "animation_frame", "npc_id"))}
        elif self.positions and kind == "osrs.poses":
            for sample in p["poses"]:
                keys = ("x", "y", "plane", "orientation", "animation", "pose_animation", "animation_frame", "npc_id")
                fields = {key: number(sample[i]) for key, i in zip(keys, (1, 2, 3, 5, 6, 7, 8, 10))}
                if len(sample) > 16 and sample[16] is not None:
                    fields["interacting"] = self.actor(sample[16])
                yield {**event, "actor": self.actor(sample[0]), **fields}
        elif self.positions and kind == "osrs.motion":
            samples = p.get("samples", [])
            packed = self.motion is not None and isinstance(samples, str)
            for sample in self.motion.samples(samples) if packed else samples:
                actor = self.actor(sample[0])
                x, y = number(sample[1]), number(sample[2])
                if self.compact and not packed:
                    # Accumulate integers per actor across scene changes. Round only on display.
                    if type(x) is not int or type(y) is not int or max(abs(x), abs(y)) > 200_000_000:
                        raise InvalidClip("invalid compact coordinates")
                    old_x, old_y = self.xy.get(actor, (0, 0))
                    self.xy[actor] = (old_x + x, old_y + y)
                    x, y = (v / 1000 for v in self.xy[actor])
                yield {**event, "actor": actor, "x": x, "y": y, "plane": number(sample[3]),
                       "orientation": number(sample[4]), "animation": number(sample[5]),
                       "animation_frame": number(sample[6]), "pose_animation": number(sample[7])}


def read_clip(path, positions=False):
    """Yield timeline dictionaries in file order. Consume to EOF before accepting output."""
    with ExitStack() as stack:
        raw = stack.enter_context(open(path, "rb"))
        data = stack.enter_context(gzip.GzipFile(fileobj=raw)) if raw.peek(2)[:2] == b"\x1f\x8b" else raw
        timeline = None
        line = used = previous = 0
        ended = False
        frames = Frames(data) if data.peek(1)[:1] == b"E" else None
        while True:
            line += 1
            try:
                if frames:
                    row, length = frames.next()
                    if row is None:
                        break
                else:
                    chunk = data.readline(MAX_LINE + 1)
                    if not chunk:
                        break
                    length = len(chunk)
                used += length
                if length > MAX_LINE or used > MAX_TOTAL or line > 250_000:
                    raise InvalidClip("recording exceeds reader limits")
                if not frames:
                    if not chunk.strip():
                        continue
                    row = json.loads(chunk.decode("utf-8"))
                if timeline is None:
                    yield header(row)
                    timeline = Timeline(row, positions)
                    continue
                if ended or row["type"] == "mccr.header":
                    raise InvalidClip("unexpected row")
                elapsed = number(row["elapsed_s"])
                if elapsed < previous:
                    raise InvalidClip("time went backwards")
                previous = elapsed
                if timeline.motion:
                    timeline.motion.extra = 0
                yield from timeline.events(row, line, elapsed)
                if timeline.motion:
                    extra = timeline.motion.extra
                    used += extra
                    if used > MAX_TOTAL or length + extra > MAX_LINE:
                        raise InvalidClip("expanded recording exceeds reader limits")
                ended = row["type"] == "mccr.capture_end"
            except InvalidClip as exc:
                raise ValueError(f"line {line}, {exc}") from None
            except (ValueError, OverflowError, RecursionError, LookupError, TypeError, AttributeError):
                # Never print rejected input, which can include chat, names or audio.
                raise ValueError(f"invalid recording at line {line}") from None
        if not ended:
            raise ValueError("incomplete recording, expected mccr.capture_end")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("recording", help="a completed local .e4d file")
    parser.add_argument("--positions", action="store_true", help="also emit actor tiles and motion")
    args = parser.parse_args()
    try:
        for event in read_clip(args.recording, positions=args.positions):
            print(json.dumps(event, allow_nan=False))
    except ValueError as exc:
        parser.error(str(exc))
    except (OSError, EOFError, zlib.error):
        parser.error("could not read recording or invalid gzip data")


if __name__ == "__main__":
    main()
