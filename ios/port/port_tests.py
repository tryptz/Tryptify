#!/usr/bin/env python3
"""Makes the phone's own unit tests compile for iPhone (docs/ios-port.md, "Tests").

app/src/test/java is read where it is, as port.py reads the app, and written
with changes that move no line:

  1. the import of tf.tryptify.jvm.*, as in port.py. JUnit 4 is
     ios/app/src/iosTest/kotlin/org/junit, over kotlin.test;
  2. @Test(expected = X::class) becomes a call of org.junit.expectThrown around
     the body, and @Test(timeout = n) loses its argument: run-tests.py
     ends a test that hangs;
  3. what Kotlin/Native does not allow in a name in backticks is taken out;
  4. a path from the app's folder, File("src/main/..."), gets the checkout in
     front: a simulated iPhone sees the Mac's files, but starts elsewhere;
  5. the edits in ios/port/test-edits/<path>.edits, as port.py's.

What is not taken is in ios/port/excluded-tests.txt with a reason: a file, or
one test of a file as path.kt::its name.

  port_tests.py <out dir>      write the files (only those that changed)
  port_tests.py --list         what is taken and what is not
"""
import fnmatch
import os
import re
import sys

# A cache beside port.py would make the app itself be ported again.
sys.dont_write_bytecode = True
import port

SOURCE = os.path.join(port.ROOT, "app/src/test/java")
APP = os.path.join(port.ROOT, "app")
# Not allowed in a name on Native, or (the comma) in Gradle's test filter.
ILLEGAL = re.compile(r"""[.;,()\[\]{}/<>:\\$&~*?#|§%@"!=]""")


def fail(message):
    print("port_tests.py: " + message, file=sys.stderr)
    sys.exit(1)


def excluded():
    with open(os.path.join(port.HERE, "excluded-tests.txt"), encoding="utf-8") as f:
        lines = (line.split("#", 1)[0].strip() for line in f)
        return [line for line in lines if line]


def tests():
    for folder, _, names in sorted(os.walk(SOURCE)):
        for name in sorted(names):
            if name.endswith(".kt"):
                yield os.path.relpath(os.path.join(folder, name), SOURCE).replace(os.sep, "/")


def code_matches(pattern, text):
    """The matches of a pattern that start in the file's code, not in a comment or a string."""
    found, i = [], 0
    while i < len(text):
        j = port.skip(text, i)
        if j != i:
            i = j
            continue
        m = pattern.match(text, i)
        if m:
            found.append(m)
            i = m.end()
        else:
            i += 1
    return found


def cut_tests(path, text, patterns):
    """Blanks the tests of those names, from @Test to the end of the function."""
    for pattern in patterns:
        found = 0
        for m in reversed(code_matches(re.compile(r"@Test\b"), text)):
            fun = re.compile(r"\bfun\s+`?([^`(\n]+)").search(text, m.end())
            if not fnmatch.fnmatchcase(fun.group(1), pattern):
                continue
            found += 1
            _, close = port.signature_end(text, text.index("`", fun.end()) if "`" in fun.group(0) else fun.start())
            j = close + 1
            while text[j] not in "{=":
                j += 1
            end = port.match(text, j, "{", "}") + 1 if text[j] == "{" else port.expression_end(text, j + 1)
            text = text[:m.start()] + re.sub(r"[^\n]", "", text[m.start():end]) + text[end:]
        if not found:
            fail(f"excluded-tests.txt: {path} has no test {pattern}")
    return text


def rewrite_test_arguments(path, text):
    for m in reversed(code_matches(re.compile(r"@Test\s*\("), text)):
        close = port.match(text, m.end() - 1, "(", ")")
        arguments = text[m.end():close].strip()
        if re.fullmatch(r"timeout\s*=\s*[\d_]+L?", arguments):
            text = text[:m.start()] + "@Test" + text[close + 1:]
            continue
        expected = re.fullmatch(r"expected\s*=\s*([\w.]+)::class", arguments)
        if not expected:
            fail(f"{path}: @Test({arguments}) is not known here")
        fun = re.compile(r"\bfun\b").search(text, close)
        _, end = port.signature_end(text, fun.end())
        call = f"org.junit.expectThrown({expected.group(1)}::class) {{"
        j = end + 1
        while text[j] not in "{=":
            j += 1
        if text[j] == "{":
            stop = port.match(text, j, "{", "}")
            text = text[:j] + "{ " + call + text[j + 1:stop] + "} }" + text[stop + 1:]
        else:
            stop = port.expression_end(text, j + 1)
            text = text[:j] + "{ " + call + text[j + 1:stop] + " } }" + text[stop:]
        text = text[:m.start()] + "@Test" + text[close + 1:]
    return text


def rewrite_names(path, text):
    seen = set()
    for m in reversed(code_matches(re.compile(r"\bfun\s+`([^`\n]+)`"), text)):
        name = " ".join(ILLEGAL.sub(" ", m.group(1)).split())
        if name in seen:
            fail(f"{path}: two tests are called {name}")
        seen.add(name)
        text = text[:m.start(1)] + name + text[m.end(1):]
    return text


def rewrite_paths(text):
    return re.sub(r'(\bFile\(\s*")(src/|\.\./|l10n/|app/src/|build/)', lambda m: m.group(1) + APP + "/" + m.group(2), text)


def port_test(path, cut):
    with open(os.path.join(SOURCE, path), encoding="utf-8") as f:
        text = f.read()
    text = port.apply_edits(path, text, "test-edits")
    text = cut_tests(path, text, cut)
    text = rewrite_paths(text)
    text = rewrite_test_arguments(path, text)
    text = rewrite_names(path, text)
    text = port.rewrite_synchronized(path, text)
    text = re.sub(r"^import kotlin\.jvm\.\w+$", "", text, flags=re.M)
    text, n = re.subn(r"^(package [\w.]+)[ \t]*;?[ \t]*$", r"\1; " + port.EXTRA_IMPORT, text, count=1, flags=re.M)
    if n != 1:
        fail(f"{path}: no package line")
    return text


WHERE = """package tf.tryptify.tests

// Written by ios/port/port_tests.py: where the phone's files are on the machine that built this.
internal const val PHONE_APP = "%s"
"""


def main():
    lines = [line.split("::", 1) for line in excluded()]
    patterns = [line[0] for line in lines if len(line) == 1]
    cut = {}
    for path, name in (line for line in lines if len(line) == 2):
        cut.setdefault(port.BASE + path.strip(), []).append(name.strip())
    used, taken, left = set(), [], []
    for path in tests():
        short = path[len(port.BASE):]
        hits = [p for p in patterns if fnmatch.fnmatch(short, p)]
        used.update(hits)
        (left if hits else taken).append(path)
    stale = [p for p in patterns if p not in used] + [p for p in cut if p not in taken]
    if stale:
        fail("excluded-tests.txt names files that are not there: " + ", ".join(stale))
    folder = os.path.join(port.HERE, "test-edits")
    for at, _, names in os.walk(folder):
        for name in names:
            path = os.path.relpath(os.path.join(at, name), folder).replace(os.sep, "/")[:-len(".edits")]
            if path not in taken:
                fail(f"test-edits/{path}.edits is for a file that is not taken")
    if sys.argv[1:] == ["--list"]:
        def count(path, cuts=()):
            with open(os.path.join(SOURCE, path), encoding="utf-8") as f:
                return len(code_matches(re.compile(r"@Test\b"), cut_tests(path, f.read(), cuts)))
        every = sum(count(p) for p in taken + left)
        here = sum(count(p, cut.get(p, ())) for p in taken)
        print(f"taken: {len(taken)} files, {here} tests")
        print(f"not taken: {len(left)} files, {every - here} tests")
        return
    if len(sys.argv) != 2:
        fail("port_tests.py <out dir>, or --list")
    files = {path: port_test(path, cut.get(path, ())) for path in taken}
    files["tf/tryptify/tests/Where.kt"] = WHERE % APP
    port.write_all(os.path.abspath(sys.argv[1]), files)


if __name__ == "__main__":
    main()
