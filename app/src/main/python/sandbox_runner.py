import contextlib
import io
import json
import os
import sys
import threading
import traceback


class LimitedOutput(io.StringIO):
    def __init__(self, limit):
        super().__init__()
        self.limit = limit
        self.truncated = False

    def write(self, value):
        remaining = self.limit - self.tell()
        if remaining <= 0:
            self.truncated = True
            return len(value)
        super().write(value[:remaining])
        if len(value) > remaining:
            self.truncated = True
        return len(value)


def run(source, timeout_ms, max_output, stdin_text=""):
    output = LimitedOutput(max_output)
    timer = threading.Timer(timeout_ms / 1000.0, lambda: os._exit(124))
    timer.daemon = True
    timer.start()
    status = "success"
    original_stdin = sys.stdin
    try:
        namespace = {"__name__": "__main__"}
        sys.stdin = io.StringIO(stdin_text or "")
        with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
            exec(compile(source, "<droidpilot-sandbox>", "exec"), namespace, namespace)
    except BaseException:
        status = "error"
        with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
            traceback.print_exc()
    finally:
        sys.stdin = original_stdin
        timer.cancel()
    text = output.getvalue()
    if output.truncated:
        text += "\\n[вывод обрезан]"
    return json.dumps({"status": status, "output": text}, ensure_ascii=False)
