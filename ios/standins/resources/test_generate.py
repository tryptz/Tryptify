#!/usr/bin/env python3
"""Checks generate.py: python3 ios/standins/resources/test_generate.py"""
import csv
import io
import lzma
import os
import sys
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
        """The XML, unescaped, is what strings.tsv says, in all 8 languages."""
        import re
        with open(os.path.join(g.ROOT, "app/l10n/strings.tsv"), encoding="utf-8") as f:
            rows = list(csv.DictReader(f, delimiter="\t"))
        self.assertGreater(len(rows), 3000)
        checked = 0
        for row in rows:
            key, _, quantity = row["key"].partition("#")
            for code, values in self.resources.values.items():
                kind = values["plurals"].get(key, {}) if quantity else values["string"]
                got = kind.get(quantity or key)
                if got is None:
                    continue
                want = row[code]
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
