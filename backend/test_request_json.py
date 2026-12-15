import unittest

from request_json import BadRequest, MAX_BODY, MAX_DEPTH, MAX_NODES, decode_object


class RequestJsonTests(unittest.TestCase):
    def test_valid_protocol_objects(self):
        self.assertEqual(decode_object(b'{}'), {})
        self.assertEqual(decode_object(b'{"a":true,"b":null,"c":["x",-1]}'),
                         {"a": True, "b": None, "c": ["x", -1]})
        self.assertEqual(decode_object('{"name":"عضو 😀"}'.encode()), {"name": "عضو 😀"})
        self.assertEqual(decode_object(br'{"name":"\ud83d\ude00"}'), {"name": "😀"})

    def test_malformed_and_ambiguous_values(self):
        for body in (None, "{}", b'', b'[]', b'null', b'{} {}', b'\xff',
                     b'\xef\xbb\xbf{}', b'{"a":1,"a":2}', br'{"a":1,"\u0061":2}',
                     b'{"a":{"x":1,"x":2}}', b'{"a":NaN}', b'{"a":Infinity}',
                     b'{"a":-Infinity}', b'{"a":1e999}', b'{"a":1.0}',
                     br'{"a":"\ud800"}', br'{"\udfff":1}', b'x' * (MAX_BODY + 1)):
            with self.subTest(body=repr(body)[:60]):
                with self.assertRaises(BadRequest):
                    decode_object(body)

    def test_integer_and_structure_bounds(self):
        for number in (-2**63, 2**63 - 1):
            self.assertEqual(decode_object((' {"n":%d}' % number).encode())["n"], number)
        for number in (-2**63 - 1, 2**63, 10**100):
            with self.assertRaises(BadRequest):
                decode_object((' {"n":%d}' % number).encode())
        with self.assertRaises(BadRequest):
            decode_object(b'{"a":' + b'[' * MAX_DEPTH + b'0' + b']' * MAX_DEPTH + b'}')
        with self.assertRaises(BadRequest):
            decode_object(b'{"a":[' + b'0,' * MAX_NODES + b'0]}')
