"""Run with python3 -B -m unittest discover -s examples from the plugin root."""

import gzip
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from read_clip import MAX_LINE, read_clip


HEADER = {
    "type": "mccr.header", "format": "mccr/0.1", "profile": "e4d.spatial/1", "game": "osrs",
    "osrs": {"profile": "e4d.osrs/7", "motion_xy": "delta-milli", "cache_revision": 225},
    "source": {"account": "private-key"}, "actors": [{"id": "player", "name": "private-player"}],
    "session": {"title": "private-title", "duration": 0},
    "clip": {"reason": "death", "title": "private-title", "at_s": 1.8, "after_s": 5},
}
NPC = "npc:private-name#17"


def row(row_type, time, user="player", **payload):
    return {"type": row_type, "elapsed_s": time, "user_id": user, "payload": payload}


END = row("mccr.capture_end", 6.8)


def encoded(*rows):
    return b"".join(json.dumps(r).encode() + b"\n" for r in rows)


class ReadClipTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.clip = Path(folder.name) / "test.e4d"

    def events(self, *rows, positions=False):
        self.clip.write_bytes(gzip.compress(encoded(HEADER, *rows, END)))
        return list(read_clip(self.clip, positions=positions))

    def test_pvp_kill_is_separate_from_boss_kills_and_anonymous(self):
        head = {**HEADER, "clip": {**HEADER["clip"], "reason": "pvp_kill"}}
        self.clip.write_bytes(gzip.compress(encoded(head, END)))
        events = list(read_clip(self.clip))
        self.assertEqual(events[0]["clip"], {"reason": "pvp_kill", "at_s": 1.8, "after_s": 5})
        self.assertNotIn("private", json.dumps(events))

    def test_hit_and_death_at_same_time_keep_order_and_actor_identity(self):
        events = self.events(
            row("mccr.capture_start", 0),
            row("presence", 0, NPC, kind="npc", npc_id=1228, present_players=["private-name"]),
            row("osrs.projectile", 1.2, NPC, source=NPC, target="player", graphic=42, end_in=0.6),
            row("osrs.hit", 1.8, source=NPC, target="player", amount=17, health_ratio=0, health_scale=99),
            row("player.death", 1.8, cause="private-name"),
        )
        self.assertEqual(events[0]["schema"], "osrs-timeline/1")
        self.assertEqual(events[0]["clip"], {"reason": "death", "at_s": 1.8, "after_s": 5})
        self.assertEqual(events[2]["actor"], events[3]["source"])
        self.assertEqual(events[4], {"type": "osrs.hit", "row": 5, "elapsed_s": 1.8, "scene": 0,
                                     "source": "actor1", "target": "player", "amount": 17,
                                     "health_ratio": 0, "health_scale": 99})
        self.assertEqual(events[5]["type"], "player.death")
        self.assertEqual(events[-1]["elapsed_s"], 6.8)
        self.assertNotIn("private", json.dumps(events))

    def test_discards_raw_speech_interface_and_unknown_fields(self):
        events = self.events(
            row("osrs.microphone", 0.2, start_s=0.1, pcm16le="AQIDBA=="),
            row("osrs.chatbox", 0.2, text="private-chat"),
            row("osrs.click", 0.2, target="private-click", tick=901),
            row("osrs.widgets", 0.3, text="private-bank"),
            row("unknown", 0.3, amount=33, text="private-text"),
            row("osrs.hit", 0.3, target="player", amount=0, text="private-text"),
            positions=True,
        )
        self.assertEqual([e["type"] for e in events], ["header", "osrs.hit", "mccr.capture_end"])
        self.assertNotIn("private", json.dumps(events))
        self.assertNotIn("AQIDBA==", json.dumps(events))
        self.assertNotIn("source", events[1])
        self.assertEqual(events[1]["amount"], 0)

    def test_fight_boundaries_boss_bar_and_npc_death(self):
        events = self.events(
            row("osrs.fight", 0, name="private-name", npc_id=1228, phase="start"),
            row("osrs.vitals", 0, hp=75, hp_max=99),
            row("osrs.boss_hp", 1, actor=NPC, hp=3, max=109, shown=True),
            row("osrs.hit", 1.4, NPC, source="player", target=NPC, amount=3, hitsplat_type=16),
            row("osrs.death", 1.4, NPC, target=NPC),
            row("osrs.boss_hp", 1.5, shown=False),
            row("osrs.fight", 6, name="private-name", npc_id=1228, phase="end"),
        )
        self.assertEqual((events[1]["phase"], events[7]["phase"]), ("start", "end"))
        self.assertEqual(events[2]["hp"], 75)
        self.assertEqual(events[3]["actor"], events[4]["target"])
        self.assertEqual(events[5]["target"], events[4]["target"])
        self.assertFalse(events[6]["shown"])
        self.assertNotIn("private", json.dumps(events))

    def test_delta_motion_persists_per_actor_across_scenes_and_rejoins(self):
        def sample(actor, x, y):
            return [actor, x, y, 0, 512, -1, 3, 808]
        rows = [
            row("osrs.motion", 0, samples=[sample("player", 3200500, 3210500), sample(NPC, 4000000, 2000000)]),
            row("mccr.actor_lifecycle", 0.5, NPC, actor_id=NPC, state="left"),
            row("mccr.scene", 0.5, segment=1),
            row("mccr.actor_lifecycle", 1.0, NPC, actor_id=NPC, state="joined"),
            row("osrs.motion", 1.0, samples=[sample(NPC, 750, -250), sample("player", -125, 0)]),
        ]
        self.assertFalse(any(e["type"] == "osrs.motion" for e in self.events(*rows)))
        events = self.events(*rows, positions=True)
        self.assertEqual((events[-3]["x"], events[-3]["y"]), (4000.75, 1999.75))
        self.assertEqual((events[-2]["x"], events[-2]["y"]), (3200.375, 3210.5))
        self.assertEqual(events[-3]["scene"], 1)
        self.assertEqual(events[2]["actor"], events[-3]["actor"])
        self.assertEqual(events[-3]["row"], events[-2]["row"])

    def test_ticks_only_where_recorded_and_pose_fields_have_distinct_layouts(self):
        events = self.events(
            row("osrs.clip_mark", 0.1, tick=501, look_back_s=20),
            row("player.position", 0.3, plane=1, osrs={"world_x": 30, "world_y": 44, "interacting": NPC}),
            row("osrs.poses", 0.3, poses=[[NPC, 31, 44, 1, 8, 1024, 33, 808, 2, -1, 21, 0, 7, 5, 3, 8, "player"]]),
            row("osrs.motion", 0.32, samples=[[NPC, 31500, 44500, 1, 1024, 33, 2, 808]]),
            positions=True,
        )
        self.assertEqual(events[1]["tick"], 501)
        self.assertNotIn("tick", events[2])
        self.assertEqual(events[2]["interacting"], events[3]["actor"])
        self.assertEqual(events[3]["interacting"], "player")
        for e in events[3:5]:
            self.assertEqual((e["animation"], e["pose_animation"], e["animation_frame"]), (33, 808, 2))

    def test_plain_session_with_absolute_coordinates_and_no_clip(self):
        header = {"type": "mccr.header", "format": "mccr/0.1", "game": "osrs"}
        self.clip.write_bytes(encoded(header, row("osrs.motion", 0, samples=[
            ["player", 3050.5, 3060.25, 0, 0, -1, 0, 808]]), END))
        events = list(read_clip(self.clip, positions=True))
        self.assertNotIn("clip", events[0])
        self.assertEqual(events[1]["y"], 3060.25)

    def test_gzip_extra_field_is_ignored(self):
        zipped = gzip.compress(encoded(HEADER, END))
        extra = b"ET\x07\x00private"
        self.clip.write_bytes(zipped[:3] + b"\x04" + zipped[4:10] + len(extra).to_bytes(2, "little")
                              + extra + zipped[10:])
        self.assertEqual(len(list(read_clip(self.clip))), 2)

    def test_refuses_incompatible_headers(self):
        for fields in [{"format": "mccr/99"}, {"game": "other"}, {"profile": "e4d.spatial/99"},
                       {"osrs": {"profile": "e4d.osrs/99"}}, {"osrs": {"motion_xy": "other"}}]:
            with self.subTest(fields=fields):
                self.clip.write_bytes(encoded({**HEADER, **fields}, END))
                with self.assertRaisesRegex(ValueError, "line 1"):
                    list(read_clip(self.clip))

    def test_refuses_invalid_and_unfinished_recordings(self):
        for data in [b"", encoded(HEADER), encoded(HEADER, row("unknown", 7), END),
                     encoded(HEADER, row("osrs.hit", 1, amount="private-text"), END),
                     encoded(HEADER, row("osrs.motion", 0.2, samples=[["player", 0.25, 99]]), END),
                     encoded(HEADER, END, END), b" " * (MAX_LINE + 1)]:
            self.clip.write_bytes(data)
            with self.assertRaises(ValueError):
                list(read_clip(self.clip, positions=True))

    def test_cli_rejects_corrupt_trailer_without_printing_file_content(self):
        self.clip.write_bytes(gzip.compress(encoded(HEADER, END))[:-5])
        run = subprocess.run([sys.executable, "-B", str(Path(__file__).with_name("read_clip.py")), str(self.clip)],
                             capture_output=True, text=True)
        self.assertNotEqual(run.returncode, 0)
        self.assertNotIn("private", run.stderr + run.stdout)
        self.assertIn("gzip", run.stderr)
