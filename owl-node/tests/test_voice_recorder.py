"""The recorder behind her listening asks for real-time priority, and she still listens where it is refused. No
PipeWire: a stand-in process takes the place of pw-record."""
import os, subprocess, sys, unittest
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp import voice as V  # noqa: E402

BLOCKS_PRIO = 83        # what PipeWire gives the audio blocks' data loops


class Recorder(unittest.TestCase):
    def setUp(self):
        self.log, self.args, real = [], [], subprocess.Popen

        def popen(args, **kw):
            self.args.append(args)
            p = real([sys.executable, "-c", "import sys; sys.stdin.read()"], stdin=subprocess.PIPE, **kw)
            self.addCleanup(lambda: (p.stdin.close(), p.wait(5), p.stdout.close()))
            return p
        self.enterContext(mock.patch.object(V.subprocess, "Popen", popen))

    def test_priority_is_set_on_the_recorder(self):
        with mock.patch.object(V.os, "sched_setscheduler") as set_:
            rec = V.open_recorder("the-mic", "wake", self.log.append)
        pid, policy, param = set_.call_args.args
        self.assertEqual(pid, rec.pid)
        self.assertEqual(policy, os.SCHED_FIFO | os.SCHED_RESET_ON_FORK)
        self.assertTrue(0 < param.sched_priority < BLOCKS_PRIO)
        self.assertEqual(self.log, [])
        self.assertEqual(self.args[0][self.args[0].index("--target") + 1], "the-mic")
        self.assertIn('node.description = "wake"', self.args[0][self.args[0].index("-P") + 1])

    def test_refused_priority_still_records(self):
        with mock.patch.object(V.os, "sched_setscheduler", side_effect=PermissionError(1, "Operation not permitted")):
            rec = V.open_recorder("the-mic", "wake", self.log.append)
        self.assertIsNone(rec.poll())
        self.assertEqual(len(self.log), 1)
        self.assertIn("without real-time priority", self.log[0])

    def test_both_ways_of_listening_use_it(self):
        with open(V.__file__) as f:
            self.assertEqual(f.read().count('"pw-record"'), 1)


if __name__ == "__main__":
    unittest.main()
