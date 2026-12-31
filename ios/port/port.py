#!/usr/bin/env python3
"""Makes the phone's own Kotlin compile for iPhone (docs/ios-port.md).

The iPhone app is not a copy of the Android app: it is built from the same
files, read where they are (app/src/main/java) at every build. This writes
them to ios/build/ported with a few mechanical changes, none of which moves a
line, so an error's line number is the phone's file's own:

  1. every file gets one more import, tf.tryptify.jvm.*, which holds what
     Kotlin on the JVM gives without an import and Kotlin/Native does not
     (System, Math, synchronized, String.format, Foo::class.java ...);
  2. an `external fun` (JNI) becomes a call of the same C++ function by name
     (tf.tryptify.jvm.Jni), so the C++ is compiled for iPhone as it is;
  3. a @Synchronized function takes its object's lock with synchronized(this);
  4. the edits in ios/port/edits/<path>.edits are made, and each must still
     match: an edit whose text has gone from the phone's file stops the build.

What is not taken is listed in ios/port/excluded.txt with a reason. A file
left out may have an iPhone file of the same package under ios/src.

  port.py <out dir>            write the files (only those that changed)
  port.py --list               what is taken and what is not
"""
import fnmatch
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
SOURCE = os.path.join(ROOT, "app/src/main/java")
BASE = "tf/monochrome/android/"
EXTRA_IMPORT = "import tf.tryptify.jvm.*"


def fail(message):
    print("port.py: " + message, file=sys.stderr)
    sys.exit(1)


def excluded():
    patterns = []
    with open(os.path.join(HERE, "excluded.txt"), encoding="utf-8") as f:
        for line in f:
            line = line.split("#", 1)[0].strip()
            if line:
                patterns.append(line)
    return patterns


def sources():
    for folder, _, names in sorted(os.walk(SOURCE)):
        for name in sorted(names):
            if name.endswith(".kt"):
                yield os.path.relpath(os.path.join(folder, name), SOURCE).replace(os.sep, "/")


def skip(text, i):
    """The index after the string, character, name in backticks or comment that starts at i, or i."""
    if text.startswith('"""', i):
        end = text.index('"""', i + 3) + 3
        while text.startswith('"', end):
            end += 1
        return end
    if text.startswith("//", i):
        end = text.find("\n", i)
        return len(text) if end < 0 else end
    if text.startswith("/*", i):
        depth, i = 1, i + 2
        while depth:
            if text.startswith("/*", i):
                depth, i = depth + 1, i + 2
            elif text.startswith("*/", i):
                depth, i = depth - 1, i + 2
            else:
                i += 1
        return i
    if text[i] == '"':
        i += 1
        while text[i] != '"':
            if text[i] == "\\":
                i += 2
            elif text.startswith("${", i):
                i = match(text, i + 1, "{", "}") + 1
            else:
                i += 1
        return i + 1
    if text[i] == "'":
        i += 1
        while text[i] != "'":
            i += 2 if text[i] == "\\" else 1
        return i + 1
    if text[i] == "`":
        return text.index("`", i + 1) + 1
    return i


def match(text, i, opener, closer):
    """The index of the closer for the opener at i."""
    depth = 0
    while i < len(text):
        j = skip(text, i)
        if j != i:
            i = j
            continue
        if text[i] == opener:
            depth += 1
        elif text[i] == closer:
            depth -= 1
            if depth == 0:
                return i
        i += 1
    raise ValueError("unbalanced " + opener)


def signature_end(text, i):
    """From `fun` at i: (name, index of '(' , index of ')')."""
    paren = text.index("(", i)
    return paren, match(text, paren, "(", ")")


def split_params(params):
    parts, depth, start, i = [], 0, 0, 0
    while i < len(params):
        j = skip(params, i)
        if j != i:
            i = j
            continue
        c = params[i]
        if c in "(<[{":
            depth += 1
        elif c in ")]}" or (c == ">" and params[i - 1] != "-"):
            depth -= 1
        elif c == "," and depth == 0:
            parts.append(params[start:i])
            start = i + 1
        i += 1
    parts.append(params[start:])
    out = []
    for part in parts:
        part = re.sub(r"/\*.*?\*/|//[^\n]*", "", part, flags=re.S)
        part = re.sub(r"@\w+(\([^)]*\))?\s*", "", part).strip()
        if part:
            name, kind = part.split(":", 1)
            out.append((name.strip(), kind.split("=")[0].strip()))
    return out


def jni_symbol(package, owner, method):
    def mangle(s):
        return s.replace("_", "_1").replace(".", "_")
    return "Java_" + mangle(package) + "_" + mangle(owner) + "_" + mangle(method)


def rewrite_external(path, text):
    package = re.search(r"^package ([\w.]+)", text, re.M).group(1)
    pattern = re.compile(r"(?<![\w.])external\s+fun\s+(\w+)")
    at = 0
    while True:
        # Not inside a comment: walk the file's code only.
        found = None
        i = at
        while i < len(text):
            j = skip(text, i)
            if j != i:
                i = j
                continue
            m = pattern.match(text, i)
            if m:
                found = m
                break
            i += 1
        if not found:
            return text
        name = found.group(1)
        paren, close = signature_end(text, found.end())
        rest = re.compile(r"[ \t]*:[ \t]*([\w?.<>]+)").match(text, close + 1)
        kind = rest.group(1) if rest else "Unit"
        end = rest.end() if rest else close + 1
        owner = owner_at(text, found.start())
        if owner is None:
            fail(f"{path}: no class around external fun {name}")
        params = split_params(text[paren + 1:close])
        symbol = jni_symbol(package, owner, name)
        args = ", ".join(n for n, _ in params)
        body = f' = Jni.call{kind.rstrip("?")}{"OrNull" if kind.endswith("?") else ""}("{symbol}", arrayOf<Any?>({args}))'
        signature = "fun " + name + text[found.end():end]
        text = text[:found.start()] + signature + body + text[end:]
        at = found.start() + len(signature) + len(body)


def owner_at(text, position):
    """The JVM name of the class or object whose braces hold the position."""
    stack, i, pending = [], 0, None
    declaration = re.compile(r"(?:(companion)\s+object(?:\s+(\w+))?|(?:class|object|interface)\s+(\w+))")
    while i < position:
        j = skip(text, i)
        if j != i:
            i = j
            continue
        c = text[i]
        if c.isalpha() and (i == 0 or not (text[i - 1].isalnum() or text[i - 1] in "_.:")):
            m = declaration.match(text, i)
            if m:
                pending = m.group(3) or m.group(2) or "Companion"
                i = m.end()
                continue
        if c == "(":
            closing = match(text, i, "(", ")")
            if closing < position:
                i = closing + 1
                continue
        if c == "{":
            stack.append(pending)
            pending = None
        elif c == "}":
            stack.pop()
        i += 1
    names = [n for n in stack if n]
    return "$".join(names).replace("$", "_00024") if names else None


def rewrite_synchronized(path, text):
    at = 0
    while True:
        i = text.find("@Synchronized", at)
        if i < 0:
            return text
        line_start = text.rfind("\n", 0, i) + 1
        if text[line_start:i].lstrip().startswith(("*", "//")):
            at = i + 1
            continue
        text = text[:i] + " " * len("@Synchronized") + text[i + len("@Synchronized"):]
        m = re.compile(r"\bfun\b").search(text, i)
        paren, close = signature_end(text, m.end())
        j = close + 1
        while text[j] not in "{=":
            j = skip(text, j) if skip(text, j) != j else j + 1
        if text[j] == "=":
            k = j + 1
            while text[k] in " \n\t":
                k += 1
            if text.startswith("synchronized", k):
                at = k
                continue
            # One expression: it ends with the line that closes what it opened.
            end = expression_end(text, k)
            text = text[:k] + "synchronized(this) { " + text[k:end] + " }" + text[end:]
            at = k
            continue
        end = match(text, j, "{", "}")
        text = text[:j] + "{ synchronized(this) {" + text[j + 1:end] + "} }" + text[end + 1:]
        at = j


def expression_end(text, i):
    """The end of the line on which the expression at i is complete."""
    while True:
        j = skip(text, i)
        if j != i:
            i = j
            continue
        c = text[i]
        if c in "({[":
            i = match(text, i, c, {"(": ")", "{": "}", "[": "]"}[c]) + 1
            continue
        if c == "\n" and not re.match(r"\s*(\?\.|\.|\?:|&&|\|\|)", text[i:]):
            return i
        i += 1


def apply_edits(path, text, folder="edits"):
    edits = os.path.join(HERE, folder, path + ".edits")
    if not os.path.exists(edits):
        return text
    with open(edits, encoding="utf-8") as f:
        content = f.read()
    blocks = re.findall(r"^<<<<( all)?\n(.*?)\n====\n(.*?)\n?>>>>$", content, re.S | re.M)
    if not blocks:
        fail(f"{edits}: no <<<< ==== >>>> block")
    for every, old, new in blocks:
        count = text.count(old)
        if count == 0 or (count > 1 and not every):
            fail(f"{edits}: this text is in the phone's file {count} times, not once:\n{old}")
        text = text.replace(old, new)
    return text


def port(path):
    with open(os.path.join(SOURCE, path), encoding="utf-8") as f:
        text = f.read()
    text = apply_edits(path, text)
    text = rewrite_synchronized(path, text)
    text = rewrite_external(path, text)
    text = re.sub(r"^import kotlin\.jvm\.\w+$", "", text, flags=re.M)
    text, n = re.subn(r"^(package [\w.]+)[ \t]*;?[ \t]*$", r"\1; " + EXTRA_IMPORT, text, count=1, flags=re.M)
    if n != 1:
        fail(f"{path}: no package line")
    return text


def write_all(out, files):
    """Writes the files that changed, by path under out, and takes away any other."""
    wanted = set()
    for path, text in files.items():
        target = os.path.join(out, path)
        wanted.add(target)
        if os.path.exists(target):
            with open(target, encoding="utf-8") as f:
                if f.read() == text:
                    continue
        os.makedirs(os.path.dirname(target), exist_ok=True)
        with open(target, "w", encoding="utf-8") as f:
            f.write(text)
    for at, _, names in os.walk(out):
        for name in names:
            if os.path.join(at, name) not in wanted:
                os.remove(os.path.join(at, name))


def main():
    patterns = excluded()
    used = set()
    taken, left = [], []
    for path in sources():
        short = path[len(BASE):] if path.startswith(BASE) else path
        hit = next((p for p in patterns if fnmatch.fnmatch(short, p)), None)
        if hit:
            used.add(hit)
            left.append(path)
        else:
            taken.append(path)
    stale = [p for p in patterns if p not in used and not any(fnmatch.fnmatch(l[len(BASE):], p) for l in left)]
    if stale:
        fail("excluded.txt names files that are not there: " + ", ".join(stale))
    folder = os.path.join(HERE, "edits")
    for at, _, names in os.walk(folder):
        for name in names:
            path = os.path.relpath(os.path.join(at, name), folder).replace(os.sep, "/")[:-len(".edits")]
            if path not in taken:
                fail(f"edits/{path}.edits is for a file that is not taken")
    if sys.argv[1:] == ["--list"]:
        lines = lambda fs: sum(open(os.path.join(SOURCE, f), encoding="utf-8").read().count("\n") for f in fs)
        print(f"taken: {len(taken)} files, {lines(taken)} lines")
        print(f"not taken: {len(left)} files, {lines(left)} lines")
        return
    write_all(os.path.abspath(sys.argv[1]), {path: port(path) for path in taken})


if __name__ == "__main__":
    main()
