"""Bounded, strict JSON object decoding for the local account API."""
import json

MAX_BODY = 16 * 1024
MAX_DEPTH = 16
MAX_NODES = 2048


class BadRequest(ValueError):
    pass


def object_pairs(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise BadRequest("Duplicate JSON property")
        result[key] = value
    return result


def reject_number(_):
    raise BadRequest("Unsupported JSON number")


def bounded_integer(raw):
    if len(raw) > 20:
        raise BadRequest("Integer out of range")
    value = int(raw)
    if not -(2**63) <= value < 2**63:
        raise BadRequest("Integer out of range")
    return value


def decode_object(body):
    if not isinstance(body, bytes) or not 1 <= len(body) <= MAX_BODY:
        raise BadRequest("Invalid request")
    try:
        value = json.loads(body.decode("utf-8"), object_pairs_hook=object_pairs,
                           parse_constant=reject_number, parse_float=reject_number,
                           parse_int=bounded_integer)
    except (ValueError, RecursionError):
        raise BadRequest("Invalid request") from None
    if not isinstance(value, dict):
        raise BadRequest("Invalid request")
    stack = [(value, 1)]
    nodes = 0
    while stack:
        item, depth = stack.pop()
        nodes += 1
        if nodes > MAX_NODES or depth > MAX_DEPTH:
            raise BadRequest("Invalid request")
        if isinstance(item, dict):
            stack.extend((key, depth + 1) for key in item)
            stack.extend((child, depth + 1) for child in item.values())
        elif isinstance(item, list):
            stack.extend((child, depth + 1) for child in item)
        elif isinstance(item, str) and any(0xD800 <= ord(c) <= 0xDFFF for c in item):
            raise BadRequest("Invalid Unicode")
    return value
