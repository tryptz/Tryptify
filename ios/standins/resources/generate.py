#!/usr/bin/env python3
"""The phone's resources, for iPhone (docs/ios-port.md).

Android's build turns app/src/main/res into the class R and a table inside
the APK. This does the same from the same files, with Python's standard
library only:

  generate.py --kotlin <dir>    R, android.R and the tables behind tf.tryptify.res.Res
  generate.py --bundle <dir>    writes <dir>/tryptify: the strings, drawables,
                                fonts and assets the app opens (<dir> is the .app)
      --no-presets              leaves out the visualizer's presets (packing
                                them takes about a minute the first time)
  generate.py --check           proves every R.<type>.<name> the phone's code
                                names exists and every drawable can be drawn

A number in R is 0x7fTTNNNN: TT the type, NNNN the place of the name in the
sorted list. The strings files hold only the values, in that order, so R and
the bundle must come from the same run of the same files: both carry a
fingerprint of the names, and the app refuses a bundle with another one.

The strings that name Android have an iPhone wording in iphone-strings.tsv
beside this file, which is laid over the app's. Its columns are those of
app/l10n/strings.tsv and one more, "for": the English the row was written
against. When the app's English changes the build stops until the row is
written again and "for" holds the new English.
"""
import argparse
import csv
import fnmatch
import hashlib
import io
import lzma
import os
import re
import shutil
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "../../.."))
MAIN = os.path.join(ROOT, "app/src/main")
RES = os.path.join(MAIN, "res")
ASSETS = os.path.join(MAIN, "assets")
PRESETS = os.path.join(MAIN, "projectm-assets/presets")
PRESET_CACHE = os.path.join(ROOT, "ios/build/presets")
APP_STRINGS = os.path.join(ROOT, "app/l10n/strings.tsv")
IPHONE_STRINGS = os.path.join(HERE, "iphone-strings.tsv")

# The app's languages (values-<folder>) and the name of each one's file. The
# names are the languages' codes, as Language.kt knows them.
LANGUAGES = {
    "en": "values", "zh": "values-zh-rCN", "ja": "values-ja", "fr": "values-fr",
    "es": "values-es", "tr": "values-tr", "de": "values-de", "it": "values-it",
}
QUANTITIES = ["zero", "one", "two", "few", "many", "other"]

# Files nothing in the app opens: notes and contact sheets for whoever draws.
UNREAD_ASSETS = ["stepmania/glyph/README.md", "stepmania/glyph/preview_*.svg"]

# What the app uses of Android's own resources, numbered in Android's range
# (0x01...); only the app's own code ever sees the numbers. The words are the ones Android shows in each of the app's languages.
ANDROID_STRINGS = {
    "cancel": (0x01040000, {"en": "Cancel", "zh": "取消", "ja": "キャンセル", "fr": "Annuler",
                            "es": "Cancelar", "tr": "İptal", "de": "Abbrechen", "it": "Annulla"}),
    "ok": (0x0104000A, {"en": "OK", "zh": "确定", "ja": "OK", "fr": "OK",
                        "es": "Aceptar", "tr": "Tamam", "de": "OK", "it": "OK"}),
}
# The wallpaper palette. An iPhone has none, so these are Material's own
# baseline, what Android shows too before a wallpaper gives it a colour.
ANDROID_COLORS = {
    "system_accent1_500": (0x0106003E, 0xFF7F67BE),
    "system_primary_light": (0x0106005D, 0xFF6750A4),
    "system_primary_dark": (0x0106007E, 0xFFD0BCFF),
    "white": (0x0106000B, 0xFFFFFFFF),
    "black": (0x0106000C, 0xFF000000),
    "transparent": (0x0106000D, 0x00000000),
}

# Colours of the app's theme that a drawable asks for: Theme.Monochrome is
# Android's dark Material, whose controls are white at 70%.
THEME_COLORS = {"?attr/colorControlNormal": 0xB3FFFFFF, "?android:attr/colorControlNormal": 0xB3FFFFFF}

ANDROID = "{http://schemas.android.com/apk/res/android}"
AAPT = "{http://schemas.android.com/aapt}"
XLIFF = "{urn:oasis:names:tc:xliff:document:1.2}"

# aapt runs in the C locale, where only these are spaces. A no-break space
# (French has one before a colon) is a letter like any other.
SPACES = " \t\n\v\f\r"


def fail(message):
    raise SystemExit("generate.py: " + message)


# --- Strings -------------------------------------------------------------

def unescape(raw):
    """The text a <string> means, as aapt2 reads it (ResourceUtils.cpp,
    StringBuilder::AppendText): outside quotes a run of spaces is one space
    and an apostrophe must be escaped; a quote only turns quoting on and off;
    a backslash escapes. The ends are trimmed before, so a quoted space at an
    end stays."""
    text = raw.strip(SPACES)
    out = []
    quote = False
    after_space = False
    i = 0
    while i < len(text):
        c = text[i]
        i += 1
        if not quote and c in SPACES:
            if not after_space:
                out.append(" ")
                after_space = True
            continue
        after_space = False
        if c == "\\":
            if i == len(text):
                break
            c = text[i]
            i += 1
            if c == "t":
                out.append("\t")
            elif c == "n":
                out.append("\n")
            elif c == "u":
                digits = text[i:i + 4]
                if not re.fullmatch(r"[0-9a-fA-F]{4}", digits):
                    raise ValueError("a \\u without four hex digits: " + raw)
                out.append(chr(int(digits, 16)))
                i += 4
            else:
                # \# \@ \? \" \' \\ mean the character; so does any other.
                out.append(c)
        elif c == '"':
            quote = not quote
        elif c == "'" and not quote:
            raise ValueError("an apostrophe that is not escaped: " + raw)
        else:
            out.append(c)
    # Two \u escapes may write one character beyond the first 65536.
    return "".join(out).encode("utf-16-le", "surrogatepass").decode("utf-16-le")


def element_text(element):
    """The raw text of a <string> or <item>; markup in it is not supported."""
    parts = [element.text or ""]
    for child in element:
        if child.tag != XLIFF + "g":
            raise ValueError(f"<{child.tag}> inside a string: styled text is not supported")
        parts.append(element_text(child))
        parts.append(child.tail or "")
    return "".join(parts)


def read_values(folder):
    """Everything in res/<folder>/*.xml, by type and name; strings unescaped."""
    out = {"string": {}, "plurals": {}, "color": {}, "dimen": {}, "style": {}}
    path = os.path.join(RES, folder)
    for name in sorted(os.listdir(path)):
        if not name.endswith(".xml"):
            continue
        where = f"{folder}/{name}"
        for node in ET.parse(os.path.join(path, name)).getroot():
            if node.tag not in out:
                fail(f"{where}: <{node.tag}> is not supported here")
            key = node.get("name")
            if key in out[node.tag]:
                fail(f"{where}: {key} is there twice")
            try:
                if node.tag == "string":
                    value = element_text(node)
                    if re.match(r"[@?][\w.:+]+/", value.strip(SPACES)):
                        raise ValueError("a reference: " + value)
                    value = unescape(value)
                elif node.tag == "plurals":
                    value = {item.get("quantity"): unescape(element_text(item)) for item in node}
                    if not set(value) <= set(QUANTITIES) or "other" not in value:
                        raise ValueError("wrong quantities")
                elif node.tag == "style":
                    value = None
                else:
                    value = (node.text or "").strip()
            except ValueError as e:
                fail(f"{where}: {key}: {e}")
            out[node.tag][key] = value
    return out


PLACEHOLDER = re.compile(r"%(?:\d+\$)?[-#+0,(]*\d*(?:\.\d+)?[a-zA-Z%]")


def read_table(path):
    with open(path, encoding="utf-8", newline="") as f:
        return list(csv.DictReader(f, delimiter="\t"))


def iphone_strings(path=IPHONE_STRINGS, app_path=APP_STRINGS):
    """The iPhone's own wording, by language and key, as the app's XML would
    have it. Stops at a row that no longer fits the app's string."""
    app = {row["key"]: row for row in read_table(app_path)}
    out = {code: {} for code in LANGUAGES}
    errors = []
    for row in read_table(path):
        key = row["key"]
        original = app.get(key)
        if original is None:
            errors.append(f"{key}: not in app/l10n/strings.tsv")
            continue
        if "#" in key:
            errors.append(f"{key}: a plural, which this table cannot hold yet")
            continue
        if key in out["en"]:
            errors.append(f"{key}: there twice")
            continue
        if row.get("for") != original["en"]:
            errors.append(f"{key}: the app's English has changed. Write the iPhone's wording again in every "
                          f"language, then put the new English in the column \"for\".\n"
                          f"    was: {row.get('for')}\n    now: {original['en']}")
        for code in LANGUAGES:
            text = row.get(code) or ""
            if not text.strip():
                errors.append(f"{key}: no {code}")
            want, got = (sorted(PLACEHOLDER.findall(t or "")) for t in (original[code], text))
            if text.strip() and want != got:
                errors.append(f"{key}: {code} has the placeholders {got}, the app's has {want}")
            if code == "fr":
                # generate_strings.py's rule: French has a no-break space before these.
                text = re.sub(r" ([:;?!])", "\u00a0\\1", text)
            out[code][key] = text
    if errors:
        fail("iphone-strings.tsv:\n  " + "\n  ".join(errors))
    return out


def table_name(name):
    return re.sub(r"[.\-]", "_", name)


def files_in(folder):
    path = os.path.join(RES, folder)
    return sorted(n for n in os.listdir(path) if not n.startswith(".")) if os.path.isdir(path) else []


class Resources:
    def __init__(self):
        self.values = {code: read_values(folder) for code, folder in LANGUAGES.items()}
        for code, own in iphone_strings().items():
            self.values[code]["string"].update(own)
        base = self.values["en"]
        for code, values in self.values.items():
            for kind in ("string", "plurals"):
                lost = sorted(set(values[kind]) - set(base[kind]))
                if lost:
                    fail(f"{LANGUAGES[code]} has what values has not: " + ", ".join(lost))

        # Every drawable-* folder must be one this knows how to read: another
        # one (a night or a density version) would be left out in silence.
        known = {"drawable", "drawable-nodpi", "font", "layout", "mipmap-anydpi", "xml", "values-v31"}
        known.update(LANGUAGES.values())
        for name in sorted(os.listdir(RES)):
            if os.path.isdir(os.path.join(RES, name)) and name not in known:
                fail(f"res/{name} is a folder this does not read yet")

        self.drawables = {}   # name -> path under res
        for folder in ("drawable", "drawable-nodpi"):
            for name in files_in(folder):
                key = name.split(".", 1)[0]
                if key in self.drawables:
                    fail(f"two drawables are named {key}")
                self.drawables[key] = f"{folder}/{name}"
        self.fonts = {n.split(".", 1)[0]: f"font/{n}" for n in files_in("font")}

        ids = set()
        for name in files_in("layout"):
            with open(os.path.join(RES, "layout", name), encoding="utf-8") as f:
                ids.update(re.findall(r"@\+id/(\w+)", f.read()))

        self.names = {
            "color": sorted(base["color"]),
            "dimen": sorted(base["dimen"]),
            "drawable": sorted(self.drawables),
            "font": sorted(self.fonts),
            "id": sorted(ids),
            "layout": sorted(n.split(".", 1)[0] for n in files_in("layout")),
            "mipmap": sorted(n.split(".", 1)[0] for n in files_in("mipmap-anydpi")),
            "plurals": sorted(base["plurals"]),
            "string": sorted(base["string"]),
            "style": sorted(base["style"]),
            "xml": sorted(n.split(".", 1)[0] for n in files_in("xml")),
        }
        self.types = sorted(self.names)
        for kind, names in self.names.items():
            if len(names) > 0xFFFF:
                fail(f"too many of {kind}")
        listed = "\n".join(f"{k}/{n}" for k in self.types for n in self.names[k])
        listed += "\n" + ",".join(sorted(ANDROID_STRINGS))
        self.fingerprint = hashlib.sha256(listed.encode()).hexdigest()[:16]

    def first(self, kind):
        """The number of the first resource of a type."""
        return 0x7F000000 | (self.types.index(kind) + 1) << 16

    def color(self, value):
        """A colour's value as a number, whatever it is written as."""
        for _ in range(10):
            value = value.strip()
            if value in THEME_COLORS:
                return THEME_COLORS[value]
            if value.startswith("@android:color/"):
                name = value.split("/", 1)[1]
                if name not in ANDROID_COLORS:
                    raise ValueError("no such colour: " + value)
                return ANDROID_COLORS[name][1]
            if value.startswith("@color/"):
                value = self.values["en"]["color"].get(value[7:], "none")
                continue
            break
        digits = value[1:]
        if not value.startswith("#") or not re.fullmatch(r"[0-9a-fA-F]+", digits) or len(digits) not in (3, 4, 6, 8):
            raise ValueError("not a colour: " + value)
        if len(digits) < 6:
            digits = "".join(c * 2 for c in digits)
        return int(digits.rjust(8, "F"), 16)

    # --- the strings files

    def strings_file(self, code):
        """One language, whole: a header, the strings, the plurals. A value
        the language has not is the English one, as Android falls back."""
        own, base = self.values[code], self.values["en"]
        strings = [own["string"].get(n, base["string"][n]) for n in self.names["string"]]
        strings += [ANDROID_STRINGS[n][1][code] for n in sorted(ANDROID_STRINGS)]
        plurals = []
        for name in self.names["plurals"]:
            forms = own["plurals"].get(name, base["plurals"][name])
            plurals.append("\x01".join(forms.get(q, "") for q in QUANTITIES))
        for text in strings + [p.replace("\x01", "") for p in plurals]:
            if re.search("[\x00\x01\x02]", text):
                fail(f"{code}: a control character in {text!r}")
        return f"tryptify-strings {self.fingerprint}\n" + "\0".join(strings) + "\x02" + "\0".join(plurals)


# --- Drawables -----------------------------------------------------------

PATH_ARGUMENTS = {"m": 2, "l": 2, "h": 1, "v": 1, "c": 6, "s": 4, "q": 4, "t": 2, "a": 7, "z": 0}
NUMBER = r"[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?"

VECTOR_ATTRIBUTES = {
    "vector": {"width", "height", "viewportWidth", "viewportHeight", "tint", "tintMode", "autoMirrored", "name"},
    "group": {"name", "rotation", "pivotX", "pivotY", "scaleX", "scaleY", "translateX", "translateY"},
    "clip-path": {"name", "pathData"},
    "path": {"name", "pathData", "fillColor", "fillAlpha", "fillType", "strokeColor", "strokeAlpha", "strokeWidth",
             "strokeLineCap", "strokeLineJoin", "strokeMiterLimit", "trimPathStart", "trimPathEnd", "trimPathOffset"},
    "gradient": {"type", "startX", "startY", "endX", "endY", "centerX", "centerY", "gradientRadius",
                 "startColor", "centerColor", "endColor", "tileMode"},
    "item": {"offset", "color"},
}
VECTOR_CHILDREN = {
    "vector": {"group", "path", "clip-path"}, "group": {"group", "path", "clip-path"},
    "path": {"attr"}, "clip-path": set(), "attr": {"gradient"}, "gradient": {"item"}, "item": set(),
}
VECTOR_WORDS = {
    "tintMode": {"src_over", "src_in", "src_atop", "multiply", "screen", "add"},
    "autoMirrored": {"true", "false"},
    "fillType": {"nonZero", "evenOdd"},
    "strokeLineCap": {"butt", "round", "square"},
    "strokeLineJoin": {"miter", "round", "bevel"},
    "type": {"linear", "radial", "sweep"},
    "tileMode": {"clamp", "repeat", "mirror", "disabled"},
}


def check_path(data):
    pieces = re.split(r"([mlhvcsqtazMLHVCSQTAZ])", data)
    if pieces[0].strip():
        raise ValueError("a path that does not start with a command: " + data[:60])
    if len(pieces) < 3:
        raise ValueError("an empty path")
    for command, arguments in zip(pieces[1::2], pieces[2::2]):
        if command in "aA":
            # The two flags of an arc may be written without anything between.
            # Compose's reader takes numbers apart by itself and knows no
            # flags, so such a path would be drawn wrong on the phone too.
            pass
        rest = re.sub(NUMBER, " ", arguments).replace(",", " ")
        if rest.strip():
            raise ValueError(f"{rest.strip()[:20]!r} in a path")
        count = len(re.findall(NUMBER, arguments))
        needed = PATH_ARGUMENTS[command.lower()]
        if needed == 0 and count or needed and (count == 0 or count % needed):
            raise ValueError(f"{command} with {count} numbers in a path")


def check_vector(resources, root):
    """Raises unless VectorXml.kt can read this vector, after localize()."""
    def visit(node, parent):
        kind = node.tag.split("}")[-1]
        if parent is not None and kind not in VECTOR_CHILDREN[parent]:
            raise ValueError(f"<{kind}> inside <{parent}>")
        if kind == "attr":
            if node.tag != AAPT + "attr" or node.get("name") not in ("android:fillColor", "android:strokeColor"):
                raise ValueError("an aapt:attr for " + str(node.get("name")))
        else:
            for key, value in node.attrib.items():
                name = key.replace(ANDROID, "")
                if name not in VECTOR_ATTRIBUTES[kind]:
                    raise ValueError(f"{name} on <{kind}>")
                if name == "pathData":
                    check_path(value)
                elif name in VECTOR_WORDS:
                    if value not in VECTOR_WORDS[name]:
                        raise ValueError(f"{name}={value}")
                elif name.endswith("Color") or name in ("tint", "color"):
                    resources.color(value)
                elif name in ("width", "height"):
                    if not re.fullmatch(NUMBER + "(dp|dip)", value):
                        raise ValueError(f"{name}={value}")
                elif name != "name" and not re.fullmatch(NUMBER, value):
                    raise ValueError(f"{name}={value}")
            if kind in ("path", "clip-path") and ANDROID + "pathData" not in node.attrib:
                raise ValueError(f"<{kind}> without a path")
        for child in node:
            visit(child, kind)

    if root.tag != "vector":
        raise ValueError("not a vector")
    for name in ("width", "height", "viewportWidth", "viewportHeight"):
        if ANDROID + name not in root.attrib:
            raise ValueError("a vector without " + name)
    visit(root, None)


def localize(resources, text):
    """A drawable's XML with every @color and ?attr written out: the bundle has no table."""
    return re.sub(r'"((?:@(?:android:)?color|\?(?:android:)?attr)/[\w.]+)"', lambda m: '"#%08X"' % resources.color(m[1]), text)


def is_vector(text):
    return ET.fromstring(text.encode()).tag == "vector"


# --- What the phone's code asks for --------------------------------------

def phone_sources():
    """(path, text without comments) of each of the phone's files the iPhone takes."""
    sys.dont_write_bytecode = True
    sys.path.insert(0, os.path.join(ROOT, "ios/port"))
    import port
    patterns = port.excluded()
    for path in port.sources():
        short = path[len(port.BASE):] if path.startswith(port.BASE) else path
        if any(fnmatch.fnmatch(short, p) or fnmatch.fnmatch(path, p) for p in patterns):
            continue
        with open(os.path.join(port.SOURCE, path), encoding="utf-8") as f:
            text = f.read()
        out, i, start = [], 0, 0
        while i < len(text):
            j = port.skip(text, i)
            if j == i:
                i += 1
                continue
            if text[i] == "/":
                out.append(text[start:i])
                start = j
            i = j
        out.append(text[start:])
        yield path, "".join(out)


def check(resources):
    errors = []
    used = {}
    for path, text in phone_sources():
        for m in re.finditer(r"(?<![\w.])((?:[a-z]\w*\.)*)R\.([a-z]\w*)\.(\w+)", text):
            where = "android" if m[1] == "android." else "app"
            if where == "app" and m[1] not in ("", "tf.monochrome.android."):
                continue
            used.setdefault((where, m[2], m[3]), path)
        for m in re.finditer(r"\bFont\(\s*(?:resId\s*=\s*)?R\.font\.\w+([^()]*)\)", text):
            # Fonts.kt: Compose's own Font(resId, ...) cannot load on iOS, and
            # ours is only taken for a call with a weight at most.
            if m[1].count(",") > 1:
                errors.append(f"{path}: {m[0]}: only Font(id) and Font(id, weight) load on iPhone")
    android = {"string": ANDROID_STRINGS, "color": ANDROID_COLORS}
    for (where, kind, name), path in sorted(used.items()):
        known = android.get(kind, {}) if where == "android" else {table_name(n) for n in resources.names.get(kind, [])}
        if name not in known:
            errors.append(f"{path}: {'android.' if where == 'android' else ''}R.{kind}.{name} is not generated")

    vectors = 0
    for name, path in sorted(resources.drawables.items()):
        if not path.endswith(".xml"):
            if not re.search(r"\.(png|webp|jpg)$", path):
                errors.append(f"{path}: not an image this can show")
            continue
        try:
            with open(os.path.join(RES, path), encoding="utf-8") as f:
                text = localize(resources, f.read())
            if is_vector(text):
                check_vector(resources, ET.fromstring(text.encode()))
                vectors += 1
            elif ("app", "drawable", name) in used:
                # Android's painterResource refuses a shape as well.
                errors.append(f"{path}: the app draws it, but it is not a vector")
        except (ValueError, ET.ParseError) as e:
            errors.append(f"{path}: {e}")
    for value in resources.values["en"]["color"].values():
        resources.color(value)
    if errors:
        print("\n".join(errors), file=sys.stderr)
        sys.exit(1)
    print(f"{len(used)} resources used, {vectors} vectors, "
          f"{len(resources.names['string'])} strings in {len(LANGUAGES)} languages: all there")


# --- Kotlin --------------------------------------------------------------

HEADER = "// Generated by ios/standins/resources/generate.py from app/src/main/res. Do not edit.\n"


def write(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    data = data.encode() if isinstance(data, str) else data
    if os.path.exists(path):
        with open(path, "rb") as f:
            if f.read() == data:
                return
    with open(path, "wb") as f:
        f.write(data)


def kotlin_int(value):
    return "0x%08X" % value if value < 0x80000000 else "0x%08X.toInt()" % value


def write_kotlin(resources, out):
    r = [HEADER, "package tf.monochrome.android\n\n",
         "/** The app's resources, by the names Android gives them. Read through tf.tryptify.res.Res. */\n", "object R {\n"]
    for kind in resources.types:
        r.append(f"    object {kind} {{\n")
        for i, name in enumerate(resources.names[kind]):
            r.append(f"        const val `{table_name(name)}`: Int = 0x{resources.first(kind) + i:08X}\n")
        r.append("    }\n")
    r.append("}\n")
    write(os.path.join(out, "tf/monochrome/android/R.kt"), "".join(r))

    a = [HEADER, "package android\n\n", "/** What the app uses of Android's own resources. */\n",
         "object R {\n    object string {\n"]
    a += [f"        const val {n}: Int = 0x{i:08X}\n" for n, (i, _) in sorted(ANDROID_STRINGS.items())]
    a.append("    }\n    object color {\n")
    a += [f"        const val {n}: Int = 0x{i:08X}\n" for n, (i, _) in sorted(ANDROID_COLORS.items())]
    a.append("    }\n}\n")
    write(os.path.join(out, "android/R.kt"), "".join(a))

    def files(paths, names):
        return ", ".join('"%s"' % os.path.basename(paths[n]) for n in names)

    colors = [resources.color(resources.values["en"]["color"][n]) for n in resources.names["color"]]
    t = [HEADER, "package tf.tryptify.res\n\n", "/** What Res needs to know of R: the first number of each type, and the files. */\n",
         "internal object ResourceTable {\n",
         f'    const val FINGERPRINT = "{resources.fingerprint}"\n']
    for kind in ("color", "drawable", "font", "plurals", "string"):
        t.append(f"    const val {kind.upper()} = 0x{resources.first(kind):08X}\n")
    t.append(f"    const val STRINGS = {len(resources.names['string'])}\n")
    t.append(f"    const val PLURALS_COUNT = {len(resources.names['plurals'])}\n")
    t.append("    val drawables = arrayOf(" + files(resources.drawables, resources.names["drawable"]) + ")\n")
    t.append("    val fonts = arrayOf(" + files(resources.fonts, resources.names["font"]) + ")\n")
    t.append("    val colors = intArrayOf(" + ", ".join(kotlin_int(c) for c in colors) + ")\n")
    t.append("    /** Android's own strings, which follow the app's in a strings file in this order. */\n")
    t.append("    val androidStrings = intArrayOf(" + ", ".join(kotlin_int(ANDROID_STRINGS[n][0]) for n in sorted(ANDROID_STRINGS)) + ")\n")
    t.append("    val androidColors = mapOf(" + ", ".join(
        f"{kotlin_int(i)} to {kotlin_int(c)}" for i, c in ANDROID_COLORS.values()) + ")\n}\n")
    write(os.path.join(out, "tf/tryptify/res/ResourceTable.kt"), "".join(t))


# --- The bundle ----------------------------------------------------------

def preset_files():
    found = []
    for folder, _, names in os.walk(PRESETS):
        for name in names:
            if name != ".DS_Store":
                found.append(os.path.relpath(os.path.join(folder, name), PRESETS).replace(os.sep, "/"))
    # Kotlin compares strings by UTF-16 unit; the presets' ids depend on it.
    return sorted(found, key=lambda n: n.encode("utf-16-be"))


def pack_presets():
    """app/build.gradle.kts's PackProjectMPresetsTask: a zip that stores, in
    one xz stream with an 8 MiB dictionary. Kept under ios/build by what is in
    it, since packing is slow and the presets hardly ever change."""
    if not os.path.isdir(PRESETS):
        fail(f"no presets at {PRESETS}")
    # Written to memory first: a zip written straight to a stream marks its
    # sizes as coming later, which a stored entry's reader refuses.
    plain = io.BytesIO()
    with zipfile.ZipFile(plain, "w", zipfile.ZIP_STORED) as z:
        for name in preset_files():
            with open(os.path.join(PRESETS, name), "rb") as f:
                z.writestr(zipfile.ZipInfo(name, (1980, 1, 1, 0, 0, 0)), f.read())
    data = plain.getbuffer()
    cached = os.path.join(PRESET_CACHE, hashlib.sha256(data).hexdigest()[:24] + ".zip.xz")
    if not os.path.exists(cached):
        os.makedirs(PRESET_CACHE, exist_ok=True)
        filters = [{"id": lzma.FILTER_LZMA2, "preset": 9, "dict_size": 8 << 20}]
        packed = lzma.compress(data, format=lzma.FORMAT_XZ, check=lzma.CHECK_CRC64, filters=filters)
        with tempfile.NamedTemporaryFile(dir=PRESET_CACHE, delete=False) as f:
            f.write(packed)
        os.replace(f.name, cached)
    return cached


def write_bundle(resources, out, presets):
    # Not "tryptify": a Mac's disk takes that for the program itself, Tryptify, beside it.
    out = os.path.join(out, "content")
    shutil.rmtree(out, ignore_errors=True)
    os.makedirs(out)
    for code in LANGUAGES:
        write(os.path.join(out, "strings", code + ".bin"), resources.strings_file(code))

    for path in resources.drawables.values():
        with open(os.path.join(RES, path), "rb") as f:
            data = f.read()
        if path.endswith(".xml"):
            data = localize(resources, data.decode())
        write(os.path.join(out, "drawable", os.path.basename(path)), data)
    for path in resources.fonts.values():
        target = os.path.join(out, "font", os.path.basename(path))
        os.makedirs(os.path.dirname(target), exist_ok=True)
        shutil.copyfile(os.path.join(RES, path), target)

    for folder, _, names in os.walk(ASSETS):
        for name in names:
            source = os.path.join(folder, name)
            path = os.path.relpath(source, ASSETS).replace(os.sep, "/")
            if name == ".DS_Store" or any(fnmatch.fnmatch(path, p) for p in UNREAD_ASSETS):
                continue
            target = os.path.join(out, "assets", path)
            os.makedirs(os.path.dirname(target), exist_ok=True)
            shutil.copyfile(source, target)
    if presets:
        target = os.path.join(out, "assets/projectm/presets.zip.xz")
        os.makedirs(os.path.dirname(target))
        shutil.copyfile(pack_presets(), target)


def main():
    parser = argparse.ArgumentParser(description="The phone's resources, for iPhone.")
    parser.add_argument("--kotlin", metavar="DIR")
    parser.add_argument("--bundle", metavar="DIR")
    parser.add_argument("--no-presets", action="store_true")
    parser.add_argument("--check", action="store_true")
    options = parser.parse_args()
    if not (options.kotlin or options.bundle or options.check):
        parser.error("nothing to do: --kotlin, --bundle or --check")
    resources = Resources()
    if options.check:
        check(resources)
    if options.kotlin:
        write_kotlin(resources, options.kotlin)
    if options.bundle:
        write_bundle(resources, options.bundle, not options.no_presets)


if __name__ == "__main__":
    main()
