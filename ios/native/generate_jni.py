#!/usr/bin/env python3
"""Finds the JNI functions in the C++ and writes how Kotlin calls them.

Kotlin/Native calls a C++ function through one plain type, TCall (jni.h):
arguments in an array of 8-byte values, the result in another. For every
Java_... function this writes a trampoline that takes them apart into the
function's own C++ signature, and one sorted table of names per library.

  generate_jni.py table <library> <out.cpp> <source>...
        the trampolines of those sources, as tryptify_jni_table_<library>
  generate_jni.py find <out.cpp> <library>...
        tryptify_jni_find and tryptify_jni_free, over those libraries' tables
  generate_jni.py list
        every function of the app's C++ and of ios/native, one name a line
  generate_jni.py check <folder of ported Kotlin>...
        every Jni.callX("Java_...") there names a function that exists, with
        the same result and the same number of arguments
"""
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
APP_CPP = os.path.join(ROOT, "app/src/main/cpp")

NUMBERS = {
    "jboolean": "(a[{0}].i != 0)",
    "jbyte": "(jbyte)a[{0}].i",
    "jchar": "(jchar)a[{0}].i",
    "jshort": "(jshort)a[{0}].i",
    "jint": "(jint)a[{0}].i",
    "jlong": "(jlong)a[{0}].i",
    "jfloat": "a[{0}].f",
    "jdouble": "a[{0}].d",
}
OBJECTS = {
    "jobject", "jclass", "jstring", "jobjectArray", "jbooleanArray", "jbyteArray", "jshortArray",
    "jintArray", "jlongArray", "jfloatArray", "jdoubleArray",
}
# What a C++ result is to port.py's Jni.callX (without OrNull).
KOTLIN_RESULT = {
    "void": "Unit", "jboolean": "Boolean", "jbyte": "Byte", "jchar": "Char", "jshort": "Short",
    "jint": "Int", "jlong": "Long", "jfloat": "Float", "jdouble": "Double", "jstring": "String",
    "jbooleanArray": "BooleanArray", "jbyteArray": "ByteArray", "jshortArray": "ShortArray",
    "jintArray": "IntArray", "jlongArray": "LongArray", "jfloatArray": "FloatArray", "jdoubleArray": "DoubleArray",
}


# Libraries an iPhone does not have (docs/ios-port.md). Kotlin asks for each with
# System.loadLibrary first, which refuses there, and then calls none of these.
NOT_HERE = (
    "Java_tf_monochrome_android_audio_usb_LibusbUacDriver_",
    "Java_tf_monochrome_android_data_presence_DiscordSocialNative_",
)


def fail(message):
    print("generate_jni.py: " + message, file=sys.stderr)
    sys.exit(1)


def without_comments(text):
    """The code alone; strings are kept whole, so a // inside one is no comment."""
    pattern = re.compile(r'//[^\n]*|/\*.*?\*/|"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\'\\\n])*\'', re.S)
    return pattern.sub(lambda m: m.group(0) if m.group(0)[0] in "\"'" else " ", text)


class Function:
    def __init__(self, name, result, params, path):
        self.name, self.result, self.params, self.path = name, result, params, path


DEFINITION = re.compile(r"(?:JNIEXPORT\s+)(?:__attribute__\s*\(\(.*?\)\)\s*)?([\w:]+)\s*(?:JNICALL\s+)?(Java_\w+)\s*\(([^()]*)\)\s*(\{|;)")


def functions(path):
    with open(path, encoding="utf-8") as f:
        text = without_comments(f.read())
    found = []
    for m in DEFINITION.finditer(text):
        result, name, params, end = m.groups()
        if end == ";":
            continue
        kinds = []
        for param in params.split(","):
            words = param.replace("*", " * ").replace("const ", " ").split()
            kinds.append("JNIEnv*" if words[:2] == ["JNIEnv", "*"] else words[0] if words else "")
        if len(kinds) < 2 or kinds[0] != "JNIEnv*" or kinds[1] not in ("jobject", "jclass"):
            fail(f"{path}: {name} does not begin (JNIEnv*, jobject): {params.strip()}")
        for kind in kinds[2:]:
            if kind not in NUMBERS and kind not in OBJECTS:
                fail(f"{path}: {name} takes a {kind}, which this does not know")
        if result not in KOTLIN_RESULT:
            fail(f"{path}: {name} returns a {result}, which this does not know")
        found.append(Function(name, result, kinds[1:], path))
    # Nothing slips by because it is written another way.
    names = set(re.findall(r"\b(Java_\w+)\s*\(", text))
    missed = names - {f.name for f in found}
    if missed:
        fail(f"{path}: could not read the signature of " + ", ".join(sorted(missed)))
    return found


def write(path, text):
    """Only when it changed, so what depends on it is not built again."""
    if os.path.exists(path):
        with open(path, encoding="utf-8") as f:
            if f.read() == text:
                return
    os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write(text)


def trampoline(f):
    args = ["&env", "nullptr"]
    for i, kind in enumerate(f.params[1:]):
        args.append(NUMBERS[kind].format(i) if kind in NUMBERS else f"static_cast<{kind}>(static_cast<jobject>(a[{i}].p))")
    call = f"{f.name}({', '.join(args)})"
    if f.result == "void":
        body = f"(void)r; {call};"
    elif f.result == "jboolean":
        body = f"r->i = {call} != 0;"
    elif f.result == "jfloat":
        body = f"const float v = {call}; r->i = 0; r->f = v;"
    elif f.result == "jdouble":
        body = f"r->d = {call};"
    elif f.result in NUMBERS:
        body = f"r->i = {call};"
    else:
        body = f"r->p = env.giveBack({call});"
    unused = "(void)a; " if len(f.params) == 1 else ""
    declared = f"extern \"C\" {f.result} {f.name}(JNIEnv*, {', '.join(f.params)});"
    return f"{declared}\nstatic void t_{f.name}(const TValue* a, TValue* r) {{ JNIEnv env; {unused}{body} }}\n"


def write_table(library, out, sources):
    found = sorted((f for path in sources for f in functions(path)), key=lambda f: f.name)
    for a, b in zip(found, found[1:]):
        if a.name == b.name:
            fail(f"{a.name} is defined twice: {a.path} and {b.path}")
    lines = ["// Written by ios/native/generate_jni.py. Not to be edited.", "#include <jni.h>", ""]
    lines += [trampoline(f) for f in found]
    lines.append("// In the names' order, for a binary search.")
    lines.append("static const TJniEntry entries[] = {")
    lines += [f'    {{"{f.name}", t_{f.name}}},' for f in found]
    lines += ["    {nullptr, nullptr}", "};", ""]
    lines.append(f'extern "C" JNIEXPORT const TJniEntry* tryptify_jni_table_{library}(int* count) {{')
    lines += [f"    *count = {len(found)};", "    return entries;", "}", ""]
    write(out, "\n".join(lines))


def write_find(out, libraries):
    tables = "\n".join(f'extern "C" const TJniEntry* tryptify_jni_table_{l}(int* count);' for l in libraries)
    names = "\n".join(f"    tryptify_jni_table_{l}," for l in libraries)
    write(out, f"""// Written by ios/native/generate_jni.py. Not to be edited.
#include <jni.h>

{tables}

static const TJniEntry* (*const tables[])(int*) = {{
{names}
}};

extern "C" JNIEXPORT TCall tryptify_jni_find(const char* symbol) {{
    if (!symbol) return nullptr;
    for (auto table : tables) {{
        int count = 0;
        const TJniEntry* entries = table(&count);
        int low = 0, high = count - 1;
        while (low <= high) {{
            const int middle = (low + high) / 2;
            const int order = strcmp(symbol, entries[middle].name);
            if (order == 0) return entries[middle].call;
            if (order < 0) high = middle - 1; else low = middle + 1;
        }}
    }}
    return nullptr;
}}

extern "C" JNIEXPORT void tryptify_jni_free(TObject* result) {{ JNIEnv::release(result); }}
""")


def all_functions():
    found = {}
    for folder in (APP_CPP, HERE):
        for at, folders, names in os.walk(folder):
            # Android's own: Discord's SDK and libusb. Tests define nothing the app calls.
            folders[:] = sorted(d for d in folders if d not in ("discord", "usb", "tests", "build"))
            for name in sorted(names):
                if name.endswith((".cpp", ".cc", ".mm")):
                    for f in functions(os.path.join(at, name)):
                        if f.name in found:
                            fail(f"{f.name} is defined twice: {found[f.name].path} and {f.path}")
                        found[f.name] = f
    return found


def arguments(text, i):
    """How many there are in the arrayOf<Any?>( whose bracket opens at i."""
    depth, count, any_text = 0, 1, False
    while True:
        c = text[i]
        if c == "(":
            depth += 1
        elif c == ")":
            depth -= 1
            if depth == 0:
                return count if any_text else 0
        elif c == "," and depth == 1:
            count += 1
        elif depth and not c.isspace():
            any_text = True
        i += 1


def check(folders):
    known = all_functions()
    call = re.compile(r'\bJni\.call(\w+?)(?:OrNull)?\(\s*"(Java_\w+)"\s*,\s*arrayOf<Any\?>(?=\()')
    problems, calls, absent = [], 0, 0
    for folder in folders:
        for at, _, names in sorted(os.walk(folder)):
            for name in sorted(names):
                if not name.endswith(".kt"):
                    continue
                with open(os.path.join(at, name), encoding="utf-8") as f:
                    text = f.read()
                for m in call.finditer(text):
                    calls += 1
                    result, symbol = m.groups()
                    f = known.get(symbol)
                    if f is None and symbol.startswith(NOT_HERE):
                        absent += 1
                        continue
                    if f is None:
                        problems.append(f"{name}: no C++ function {symbol}")
                        continue
                    if KOTLIN_RESULT[f.result] != result:
                        problems.append(f"{name}: {symbol} returns {f.result}, Kotlin expects {result}")
                    given = arguments(text, m.end())
                    if given != len(f.params) - 1:
                        problems.append(f"{name}: {symbol} takes {len(f.params) - 1} arguments, Kotlin gives {given}")
    print(f"{calls} calls into {len(known)} native functions, {absent} of them of a library an iPhone does not have")
    if problems:
        fail("Kotlin and C++ disagree:\n  " + "\n  ".join(problems))


def main():
    args = sys.argv[1:]
    if args[:1] == ["table"] and len(args) > 3:
        write_table(args[1], args[2], args[3:])
    elif args[:1] == ["find"] and len(args) > 2:
        write_find(args[1], args[2:])
    elif args == ["list"]:
        print("\n".join(sorted(all_functions())))
    elif args[:1] == ["check"] and len(args) > 1:
        check(args[1:])
    else:
        print(__doc__.strip())
        sys.exit(2)


if __name__ == "__main__":
    main()
