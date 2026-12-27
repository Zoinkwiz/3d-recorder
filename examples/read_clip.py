"""Read an OSRS 3D Replay Recorder file as a local combat timeline. Python 3.9+."""

import argparse
import gzip
import json
import math
import sys
import zlib
from contextlib import ExitStack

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
    if osrs.get("motion_xy", "") not in ("", "delta-milli"):
        raise InvalidClip("unsupported motion encoding")
    result = {"type": "header", "schema": "osrs-timeline/1", **select(osrs, ("cache_revision",))}
    if "clip" in row:
        clip = row["clip"]
        reason = clip.get("reason")
        result["clip"] = {"reason": reason if reason in REASONS else "other",
                          **select(clip, ("at_s", "after_s"))}
    return result


class Timeline:
    def __init__(self, first, positions):
        self.positions = positions
        self.compact = first.get("osrs", {}).get("motion_xy") == "delta-milli"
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
            for sample in p["samples"]:
                actor = self.actor(sample[0])
                x, y = number(sample[1]), number(sample[2])
                if self.compact:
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
        while chunk := data.readline(MAX_LINE + 1):
            line += 1
            used += len(chunk)
            if len(chunk) > MAX_LINE or used > MAX_TOTAL or line > 250_000:
                raise ValueError("recording exceeds reader limits")
            if not chunk.strip():
                continue
            try:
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
                yield from timeline.events(row, line, elapsed)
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
