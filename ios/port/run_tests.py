#!/usr/bin/env python3
"""Runs a Kotlin/Native test program to its end, whatever a test does to it.

The program is one process with thousands of tests in it, on a Mac that took an
hour to build it. A test that crashes would take every test after it along,
and one that hangs would never end. So the output is read as it comes; when the
program ends or falls silent in a test, that test is told as crashed or hung,
and the program is started again for the tests that are left.

  run_tests.py <program> <out folder> [--name app] [--silence 120] [--runner "xcrun simctl spawn <device>"]

Leaves <name>.log (all of the output), <name>.xml (JUnit's form) and
<name>.md (what failed and why). Ends with 1 when a test failed.
"""
import argparse
import os
import queue
import re
import shlex
import subprocess
import sys
import threading
import time
from xml.sax.saxutils import escape, quoteattr

MARK = re.compile(r"\[( RUN      |       OK |  FAILED  |----------)\] (.*)$")
TOOK = re.compile(r" \((\d+) ms\)$")


class Run:
    def __init__(self, options):
        self.command = shlex.split(options.runner) + [options.program]
        self.program = options.program
        self.silence = options.silence
        self.left = {}      # class -> the names of its tests still to run
        self.results = []   # (class, test, "passed" and so on, ms, output)

    def start(self, *arguments):
        return subprocess.Popen(
            self.command + list(arguments), stdin=subprocess.DEVNULL,
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, encoding="utf-8", errors="replace",
        )

    def stop(self, process):
        """A program in the simulator lives on when what started it is killed."""
        process.kill()
        subprocess.run(["pkill", "-9", "-f", self.program], check=False)
        process.wait()

    def list(self, log):
        process = self.start("--ktest_list_tests")
        text, _ = process.communicate(timeout=600)
        log.write(text)
        suite = None
        for line in text.splitlines():
            if line.startswith("  ") and suite:
                self.left[suite].append(line[2:])
            elif re.fullmatch(r"[^\s\[]\S*\.", line):
                suite = line[:-1]
                self.left[suite] = []
        self.left = {s: t for s, t in self.left.items() if t}
        return sum(map(len, self.left.values()))

    def split(self, full):
        """Class and test of the runner's "class.test"; neither may be known by its dots."""
        for suite, tests in self.left.items():
            if full.startswith(suite + ".") and full[len(suite) + 1:] in tests:
                return suite, full[len(suite) + 1:]
        return None

    def told(self, suite, test, outcome, ms=0, output=()):
        self.results.append((suite, test, outcome, ms, "".join(output)))
        self.left[suite].remove(test)
        if not self.left[suite]:
            del self.left[suite]

    def filter(self, whole):
        """The tests left. A class none of whose tests has run is named by itself."""
        names = []
        for suite, tests in self.left.items():
            names += [suite] if suite in whole else [f"{suite}.{t}" for t in tests]
        return "--ktest_gradle_filter=" + ",".join(n.replace("=", "*") for n in names)

    def once(self, log, *arguments):
        process = self.start(*arguments)
        lines = queue.Queue()

        def read():
            for line in process.stdout:
                lines.put(line)
            lines.put(None)
        threading.Thread(target=read, daemon=True).start()
        current, suite, output, hung = None, None, [], False
        while True:
            try:
                line = lines.get(timeout=self.silence)
            except queue.Empty:
                hung = True
                self.stop(process)
                break
            if line is None:
                break
            log.write(line)
            mark = MARK.search(line)
            if not mark:
                output.append(line)
                continue
            kind, rest = mark.group(1).strip(), mark.group(2)
            if kind.startswith("---"):
                named = re.fullmatch(r"\d+ tests from (\S+)", rest)
                suite, output = named.group(1) if named else None, []
            elif kind == "RUN":
                current, output = self.split(rest), []
            elif current and rest.startswith(f"{current[0]}.{current[1]} ("):
                ms = int(TOOK.search(rest).group(1))
                output.append(line[:mark.start()])
                self.told(*current, "passed" if kind == "OK" else "failed", ms, () if kind == "OK" else output)
                current, output = None, []
        code = process.wait()
        # It ends with 1 when a test failed, and that has been told.
        if not hung and code in (0, 1) and not current and suite not in self.left:
            return
        how = f"hung: silent for {self.silence} s" if hung else f"crashed: the program ended with {code}"
        if current:
            output.append(f"-- {how}\n")
            self.told(*current, how.split(":")[0], 0, output[-200:])
        elif suite in self.left:
            # Before its first test or after its last: @BeforeClass, @AfterClass.
            for test in list(self.left[suite]):
                self.told(suite, test, how.split(":")[0], 0, output[-200:] + [f"-- {how}, in no test of {suite}\n"])
        log.write(f"-- {how}\n")
        log.flush()

    def all(self, log):
        whole = set(self.left)
        arguments = []
        while self.left:
            before = len(self.results)
            self.once(log, *arguments)
            if len(self.results) == before:
                # Ignored ones are never told of.
                for suite, tests in list(self.left.items()):
                    for test in list(tests):
                        self.told(suite, test, "not run")
                break
            whole &= {s for s in self.left if not any(r[0] == s for r in self.results)}
            arguments = [self.filter(whole)]


def short(output, lines=14):
    """The message and the first of its lines that are ours."""
    kept, frames = [], 0
    for line in output.splitlines():
        frame = re.match(r"\s*at \d+\s+\S+\s+0x[0-9a-f]+\s+(.*)$", line)
        if not frame:
            kept.append(line[:400])
        elif re.search(r"tf\.|java\.|android", frame.group(1)) and frames < 6:
            frames += 1
            kept.append("    " + frame.group(1)[:200])
    return "\n".join(kept if len(kept) <= lines else kept[-lines:])


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("program")
    parser.add_argument("out")
    parser.add_argument("--name", default="tests")
    parser.add_argument("--silence", type=int, default=120)
    parser.add_argument("--runner", default="")
    options = parser.parse_args()
    options.program = os.path.abspath(options.program)
    os.makedirs(options.out, exist_ok=True)
    began = time.time()
    run = Run(options)
    base = os.path.join(options.out, options.name)
    with open(base + ".log", "w", encoding="utf-8") as log:
        count = run.list(log)
        run.all(log)
    counts = {}
    for _, _, outcome, _, _ in run.results:
        counts[outcome] = counts.get(outcome, 0) + 1
    line = f"{options.name}: {count} tests, " + ", ".join(f"{n} {o}" for o, n in sorted(counts.items(), reverse=True)) + f", {time.time() - began:.0f} s"
    print(line)
    if not count:
        with open(base + ".log", encoding="utf-8") as log:
            print("it did not start:\n" + log.read()[-3000:])
    bad = [r for r in run.results if r[2] in ("failed", "crashed", "hung")]
    with open(base + ".md", "w", encoding="utf-8") as f:
        f.write(f"### {line}\n")
        for suite, test, outcome, _, output in bad:
            f.write(f"\n**{suite}** `{test}` {outcome}\n```\n{short(output)}\n```\n")
    with open(base + ".xml", "w", encoding="utf-8") as f:
        f.write(f'<?xml version="1.0" encoding="UTF-8"?>\n<testsuite name={quoteattr(options.name)} tests="{len(run.results)}" failures="{len(bad)}">\n')
        for suite, test, outcome, ms, output in run.results:
            f.write(f"<testcase classname={quoteattr(suite)} name={quoteattr(test)} time=\"{ms / 1000}\"")
            if outcome == "passed":
                f.write("/>\n")
            else:
                clean = re.sub(r"[^\t\n\x20-\ud7ff\ue000-\ufffd]", "?", output)
                f.write(f"><{'skipped' if outcome == 'not run' else 'failure'} message={quoteattr(outcome)}>{escape(clean)}</{'skipped' if outcome == 'not run' else 'failure'}></testcase>\n")
        f.write("</testsuite>\n")
    sys.exit(1 if bad or not count else 0)


if __name__ == "__main__":
    main()
