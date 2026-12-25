"""For `fastapi dev`. The container runs `python -m opeka serve`."""

from opeka.app import create_app
from opeka.config import Config
from opeka.server import open_server

app = create_app(lambda: open_server(Config.from_env()))
