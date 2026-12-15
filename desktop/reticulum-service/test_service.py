# SPDX-License-Identifier: GPL-3.0-or-later
import json
import socket
import threading
import unittest
from unittest.mock import patch
import service

class ServiceTest(unittest.TestCase):
    def exchange(self, requests):
        left, right = socket.socketpair()
        results = []
        def worker():
            with left:
                service.serve(left, "test-secret-123456789", "/mock")
        t = threading.Thread(target=worker, daemon=True)
        t.start()
        with right:
            right.settimeout(3)
            with right.makefile("rb") as reader:
                for request in requests:
                    right.sendall((json.dumps(request) + "\n").encode())
                    results.append(json.loads(reader.readline()))
        t.join(3)
        self.assertFalse(t.is_alive())
        return results

    def test_auth_rejection(self):
        with patch.object(service.engine, "set_bridge") as bridge:
            self.assertFalse(self.exchange([{"req":1,"cmd":"hello","token":"wrong"}])[0]["ok"])
            bridge.assert_not_called()

    def test_request_lifecycle(self):
        with patch.object(service.engine, "start", return_value="test-id"), \
             patch.object(service.engine, "send_lxmf", return_value="test-packet"):
            replies = self.exchange([
                {"req":1,"cmd":"hello","token":"test-secret-123456789"},
                {"req":2,"cmd":"send","dest":"abcd","text":"hello"},
                {"req":3,"cmd":"start","name":"test"},
                {"req":4,"cmd":"send","dest":"abcd","text":"hello"},
            ])
            self.assertEqual([True, False, True, True], [r["ok"] for r in replies])
            self.assertEqual("test-packet", replies[-1]["value"])

if __name__ == "__main__":
    unittest.main()
