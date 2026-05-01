import os

from flask import Flask
from flask_socketio import SocketIO

from config import SYMBOL_DIR

try:
    import eventlet  # noqa: F401
    EVENTLET_OK = True
except Exception:
    EVENTLET_OK = False

app = Flask(
    __name__,
    template_folder=os.path.join(os.path.dirname(__file__), "..", "templates"),
    static_folder=os.path.join(os.path.dirname(__file__), "..", "static"),
)
app.config["SECRET_KEY"] = "svc-monitor-secret"

socketio = SocketIO(
    app,
    cors_allowed_origins="*",
    async_mode="eventlet" if EVENTLET_OK else "threading",
)

os.makedirs(SYMBOL_DIR, exist_ok=True)
