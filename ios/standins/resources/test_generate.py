#!/usr/bin/env python3
"""Checks generate.py: python3 ios/standins/resources/test_generate.py"""
import csv
import io
import lzma
import os
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET
import zipfile

sys.dont_write_bytecode = True
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import generate as g


def value(xml):
    """The text of one <string> with this in it."""
    return g.unescape(g.element_text(ET.fromstring(f"<string>{xml}</string>")))


class Unescape(unittest.TestCase):
    def test_escapes(self):
        self.assertEqual(value(r"Trypt\'s \"best\" \\ \@home \?no \#1"), "Trypt's \"best\" \\ @home ?no #1")
        self.assertEqual(value(r"one\ntwo\tthree"), "one\ntwo\tthree")
        self.assertEqual(value(r"\u00a0x\u2019\uD83C\uDFB5"), "\u00a0x\u2019\U0001F3B5")
        self.assertEqual(value(r"\q"), "q")

    def test_backslash_before_n_is_not_a_line(self):
        self.assertEqual(value(r"C:\\new"), "C:\\new")

    def test_spaces(self):
        self.assertEqual(value("  a \n   b  "), "a b")
        self.assertEqual(value('"  a   b "'), "  a   b ")
        self.assertEqual(value('a "  " b'), "a    b")
        self.assertEqual(value(r"a \n b"), "a \n b")
        # Only ASCII spaces are spaces to aapt.
        self.assertEqual(value("Titre\u00a0: \u3000x\u00a0"), "Titre\u00a0: \u3000x\u00a0")

    def test_quotes(self):
        self.assertEqual(value('"it\'s"'), "it's")
        with self.assertRaises(ValueError):
            value("it's")
        with self.assertRaises(ValueError):
            value(r"\u12")

    def test_entities_come_first(self):
        self.assertEqual(value("a &amp;&lt;b&gt; &#160;c"), "a &<b> \u00a0c")

    def test_markup_is_refused(self):
        with self.assertRaises(ValueError):
            value("a <b>c</b>")


class Real(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.resources = g.Resources()

    def test_every_string_is_the_tables(self):
        """The XML, unescaped, is what strings.tsv says, in all 8 languages,
        but for what iphone-strings.tsv says in its place."""
        import re
        with open(os.path.join(g.ROOT, "app/l10n/strings.tsv"), encoding="utf-8") as f:
            rows = list(csv.DictReader(f, delimiter="\t"))
        self.assertGreater(len(rows), 3000)
        iphone = {row["key"]: row for row in g.read_table(g.IPHONE_STRINGS)}
        checked = 0
        for row in rows:
            key, _, quantity = row["key"].partition("#")
            for code, values in self.resources.values.items():
                kind = values["plurals"].get(key, {}) if quantity else values["string"]
                got = kind.get(quantity or key)
                if got is None:
                    continue
                want = iphone.get(row["key"], row)[code]
                if code == "fr":
                    want = re.sub(r" ([:;?!])", "\u00a0\\1", want)
                if want == want.strip():
                    want = re.sub(" +", " ", want)  # aapt's rule, and Android shows one
                self.assertEqual(got, want, f"{code} {row['key']}")
                checked += 1
        self.assertGreater(checked, 25000)

    def test_a_file_has_every_string(self):
        n = len(self.resources.names["string"])
        for code in g.LANGUAGES:
            header, body = self.resources.strings_file(code).split("\n", 1)
            strings, plurals = body.split("\x02")
            strings = strings.split("\0")
            self.assertEqual(len(strings), n + len(g.ANDROID_STRINGS))
            self.assertEqual(strings[self.resources.names["string"].index("app_name")], "Tryptify")
            self.assertEqual(len(plurals.split("\0")), len(self.resources.names["plurals"]))
            self.assertTrue(all(p.count("\x01") == 5 for p in plurals.split("\0")))

    def test_colors(self):
        self.assertEqual(self.resources.color("#abc"), 0xFFAABBCC)
        self.assertEqual(self.resources.color("#8abc"), 0x88AABBCC)
        self.assertEqual(self.resources.color("#010203"), 0xFF010203)
        self.assertEqual(self.resources.color("@color/ic_launcher_background"), 0xFF000000)
        self.assertEqual(g.localize(self.resources, 'a="?attr/colorControlNormal"'), 'a="#B3FFFFFF"')

    def test_paths(self):
        g.check_path("M9.1,8.23 L15.48,12.0-.5.5 h-0.0 a6.1,6.1 0 0 1 -6.1,6.1Z")
        for bad in ("", "9,9L1,1", "M1", "M1,1 X3", "M1,1z4"):
            with self.assertRaises(ValueError):
                g.check_path(bad)


class IphoneStrings(unittest.TestCase):
    """iphone-strings.tsv, laid over the app's strings."""

    APP = {"key": "hello", "en": "Android has %1$s", "zh": "Android %1$s", "ja": "Android %1$s", "fr": "Android : %1$s",
           "es": "Android %1$s", "tr": "Android %1$s", "de": "Android %1$s", "it": "Android %1$s"}

    def lay(self, *changes, app=APP):
        """What the rows give: each is the app's row for iPhone, with these changes."""
        good = {k: v.replace("Android", "iOS") for k, v in self.APP.items()}
        good["for"] = self.APP["en"]
        with tempfile.TemporaryDirectory() as folder:
            paths = []
            for name, rows in (("iphone.tsv", [good | c for c in changes]), ("app.tsv", [app])):
                paths.append(os.path.join(folder, name))
                with open(paths[-1], "w", encoding="utf-8", newline="") as f:
                    f.write("\n".join("\t".join(r) for r in [list(rows[0]), *(r.values() for r in rows)]) + "\n")
            return g.iphone_strings(*paths)

    def refused(self, *changes, **more):
        with self.assertRaises(SystemExit) as stop:
            self.lay(*changes, **more)
        return str(stop.exception)

    def test_a_good_row(self):
        got = self.lay({})
        self.assertEqual(got["en"], {"hello": "iOS has %1$s"})
        self.assertEqual(got["fr"], {"hello": "iOS\u00a0: %1$s"})

    def test_a_key_the_app_has_not(self):
        self.assertIn("hallo: not in app/l10n/strings.tsv", self.refused({"key": "hallo"}))

    def test_a_key_twice(self):
        self.assertIn("hello: there twice", self.refused({}, {}))

    def test_a_plural(self):
        self.assertIn("a plural", self.refused({"key": "n#one"}, app=self.APP | {"key": "n#one"}))

    def test_an_empty_language(self):
        for code in g.LANGUAGES:
            self.assertIn(f"hello: no {code}", self.refused({code: " "}))

    def test_other_placeholders(self):
        for text in ("iOS", "iOS %2$s", "iOS %1$d", "iOS %1$s %1$s", "iOS %1$s %d"):
            self.assertIn("hello: de has the placeholders", self.refused({"de": text}))

    def test_a_changed_original(self):
        said = self.refused({}, app=self.APP | {"en": "Android had %1$s"})
        self.assertIn("hello: the app's English has changed", said)
        self.assertIn("was: Android has %1$s", said)
        self.assertIn("now: Android had %1$s", said)
        self.assertIn("has changed", self.refused({"for": ""}))

    def test_every_refusal_is_told_at_once(self):
        said = self.refused({"de": "", "it": "iOS"})
        self.assertIn("no de", said)
        self.assertIn("it has the placeholders", said)

    def test_the_real_table(self):
        with open(g.IPHONE_STRINGS, encoding="utf-8") as f, open(g.APP_STRINGS, encoding="utf-8") as app:
            self.assertEqual(f.readline().rstrip("\n"), app.readline().rstrip("\n") + "\tfor")
        rows = g.read_table(g.IPHONE_STRINGS)
        resources = g.Resources()
        self.assertGreater(len(rows), 10)
        for row in rows:
            for code in g.LANGUAGES:
                self.assertNotIn("Android", row[code], f"{code} {row['key']}")
                self.assertEqual(resources.values[code]["string"][row["key"]].replace("\u00a0", " "), row[code].replace("\u00a0", " "))


class Presets(unittest.TestCase):
    def test_the_pack(self):
        with lzma.open(g.pack_presets()) as f:
            data = f.read()
        with zipfile.ZipFile(io.BytesIO(data)) as z:
            entries = z.infolist()
        self.assertEqual([e.filename for e in entries], g.preset_files())
        # A reader that goes through it as a stream needs the sizes up front.
        self.assertTrue(all(e.compress_type == zipfile.ZIP_STORED and not e.flag_bits & 8 for e in entries))


if __name__ == "__main__":
    unittest.main()
