"""microWakeWord models next to openWakeWord ones (voice.wake_model / voice.wake_model_2): a <name>.json manifest of
type "micro" in /var/lib/owl-node/wake-models is a choice of its own and its .tflite is not listed twice; the second
slot adds a detector fed the same audio; a detection names the model that heard it. No TFLite needed: LocalWake is
replaced by a fake, except in the last test, which runs a real manifest when pymicro-wakeword is installed."""
import json, os, shutil, sys, tempfile, unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode import config  # noqa: E402
from owlnode.dsp import voice as V  # noqa: E402


def manifest(word, model):
    return {"type": "micro", "wake_word": word, "model": model, "trained_languages": ["en"], "version": 2,
            "micro": {"probability_cutoff": 0.9, "sliding_window_size": 5, "feature_step_size": 10,
                      "tensor_arena_size": 30000, "minimum_esphome_version": "2024.7.0"}}


class Models(unittest.TestCase):
    def setUp(self):
        self._saved, config.STATE_DIR = config.STATE_DIR, tempfile.mkdtemp(prefix="owl-wake-")
        d = V.wake_models_dir()
        os.makedirs(d)
        with open(os.path.join(d, "hey_nyx.json"), "w") as f:
            json.dump(manifest("Hey Nyx", "hey_nyx.tflite"), f)
        for name in ("hey_nyx.tflite", "my_oww_word.tflite"):
            open(os.path.join(d, name), "wb").close()
        with open(os.path.join(d, "notes.json"), "w") as f:
            json.dump({"type": "openwakeword"}, f)      # not a micro manifest: ignored

    def tearDown(self):
        shutil.rmtree(config.STATE_DIR, ignore_errors=True)
        config.STATE_DIR = self._saved

    def test_listed_once_with_label(self):
        models = V.available_wake_models()
        self.assertEqual(models[:len(V.BUILTIN_WAKE_MODELS)], list(V.BUILTIN_WAKE_MODELS))
        self.assertEqual(models[len(V.BUILTIN_WAKE_MODELS):], ["hey_nyx", "my_oww_word"])
        self.assertEqual(V.wake_label("hey_nyx"), "Hey Nyx")
        self.assertEqual(V.wake_label("hey_mycroft"), "Hey Mycroft")
        self.assertTrue(V._micro_manifest("hey_nyx"))
        self.assertIsNone(V._micro_manifest("notes"))


class FakeWake:
    def __init__(self, model_id, hears=False):
        self.id, self.hears, self.score, self.closed = model_id, hears, 0.99, False

    def process(self, pcm, cutoff=None):
        return self.hears

    def reset(self):
        pass

    def close(self):
        self.closed = True


class Slots(unittest.TestCase):
    def setUp(self):
        self._lw = V.LocalWake
        V.LocalWake = lambda mid: FakeWake(mid, hears=(mid == "hey_nyx"))

    def tearDown(self):
        V.LocalWake = self._lw

    def test_wake_ids(self):
        class Fake:
            wake_ids = V.Voice.wake_ids
        v = Fake()
        v.wake_model, v.wake_model_2 = "hey_mycroft", "no_wake_word"
        self.assertEqual(v.wake_ids(), ("hey_mycroft",))
        v.wake_model_2 = "hey_nyx"
        self.assertEqual(v.wake_ids(), ("hey_mycroft", "hey_nyx"))
        v.wake_model_2 = "hey_mycroft"                  # the same word twice is one detector
        self.assertEqual(v.wake_ids(), ("hey_mycroft",))

    def test_set_reports_the_model_that_heard(self):
        ws = V.WakeSet(("hey_mycroft", "hey_nyx"))
        self.assertEqual(ws.id, ("hey_mycroft", "hey_nyx"))
        self.assertTrue(ws.process(b"\0" * 640))
        self.assertEqual(ws.hit.id, "hey_nyx")
        ws.close()
        self.assertTrue(all(d.closed for d in ws.dets))

    def test_a_broken_second_model_closes_the_first(self):
        made = []

        def lw(mid):
            if mid == "broken":
                raise ValueError("bad model")
            made.append(FakeWake(mid))
            return made[-1]
        V.LocalWake = lw
        with self.assertRaises(ValueError):
            V.WakeSet(("hey_mycroft", "broken"))
        self.assertTrue(made[0].closed)


NOCTURNA = os.path.expanduser("~/wake-word-models/nocturna.json")


@unittest.skipUnless(os.path.isfile(NOCTURNA), "no microWakeWord model on this machine")
class RealMicro(unittest.TestCase):
    def test_silence_does_not_wake(self):
        try:
            import pymicro_wakeword  # noqa: F401
        except ImportError:
            self.skipTest("pymicro-wakeword not installed")
        saved, config.STATE_DIR = config.STATE_DIR, tempfile.mkdtemp(prefix="owl-wake-")
        try:
            os.makedirs(V.wake_models_dir())
            for f in ("nocturna.json", "nocturna.tflite"):
                shutil.copy(os.path.join(os.path.dirname(NOCTURNA), f), V.wake_models_dir())
            w = V.LocalWake("nocturna")
            self.assertEqual((w.kind, w.threshold), ("micro", 0.97))
            self.assertFalse(any(w.process(b"\0" * 640) for _ in range(200)))
            w.close()
        finally:
            shutil.rmtree(config.STATE_DIR, ignore_errors=True)
            config.STATE_DIR = saved


if __name__ == "__main__":
    unittest.main()
