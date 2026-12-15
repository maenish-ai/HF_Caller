import unittest

from identity_policy import display_name


class IdentityPolicyTest(unittest.TestCase):
    def test_valid_names(self):
        for raw, expected in [("  عضو  ", "عضو"), ("A", "A"), ("a" * 100, "a" * 100),
                              ("👩\u200d💻", "👩\u200d💻"), ("نام\u200cکاربر", "نام\u200cکاربر")]:
            with self.subTest(raw=raw):
                self.assertEqual(display_name(raw), expected)

    def test_invalid_values(self):
        for value in (None, 42, [], {}, "", "   ", "a" * 101):
            with self.subTest(value=value):
                with self.assertRaises(ValueError):
                    display_name(value)

    def test_reject_controls_and_direction_overrides(self):
        codes = list(range(32)) + list(range(127, 160)) + [0x061c, 0x200e, 0x200f]
        codes += list(range(0x202a, 0x202f)) + list(range(0x2066, 0x206a)) + [0xd800, 0xdfff]
        for code in codes:
            for value in (chr(code) + "A", "A" + chr(code), "A" + chr(code) + "B"):
                with self.subTest(code=code, value=repr(value)):
                    with self.assertRaises(ValueError):
                        display_name(value)
