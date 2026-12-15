"""Shared display-name validation for local account boundaries."""
import unicodedata


def display_name(value: object) -> str:
    if not isinstance(value, str):
        raise ValueError("Invalid display name")
    if any(unicodedata.category(c) in ("Cc", "Cs") or
           ord(c) in (0x061c, 0x200e, 0x200f) or
           0x202a <= ord(c) <= 0x202e or 0x2066 <= ord(c) <= 0x2069
           for c in value):
        raise ValueError("Invalid display name")
    name = value.strip()
    if not 1 <= len(name) <= 100:
        raise ValueError("Invalid display name")
    return name
