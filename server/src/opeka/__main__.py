"""Commands: serve, init, address, restore, export, check-library, plan, set-password, test-alert."""

import argparse
import getpass
import logging
import os
import sys
from contextlib import nullcontext

import uvicorn

from opeka.app import create_app
from opeka.backup import list_backups
from opeka.certificate import what_to_enter
from opeka.clock import home
from opeka.config import Config
from opeka.errors import Refused
from opeka.export import export_beside_the_server
from opeka.library import Invalid, read_library
from opeka.notify import notify
from opeka.plans import approve, show
from opeka.restore import restore
from opeka.server import open_server
from opeka.setup import init, set_password
from opeka.storage import check_markers


def ask_password() -> str:
    if not sys.stdin.isatty():
        return sys.stdin.readline().rstrip("\n")
    password = getpass.getpass("Choose a password for the app: ")
    if getpass.getpass("Type it again: ") != password:
        raise Refused("The passwords differ. Nothing was changed.")
    return password


def serve(config: Config) -> None:
    # Opened before the web server starts, so a refusal is one clear line in the log.
    with open_server(config) as server:
        uvicorn.run(create_app(lambda: nullcontext(server)), host="0.0.0.0", port=8000, workers=1)


def main() -> int:
    parser = argparse.ArgumentParser(prog="opeka")
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("serve", help="run the server")
    commands.add_parser("init", help="test the storage and create the database, once")
    commands.add_parser("address", help="show the address and the certificate's fingerprint, to compare with the app")
    restoring = commands.add_parser("restore", help="go back to a backup; without a file, list the backups")
    restoring.add_argument("file", nargs="?", help="the name of a file in the backup folder")
    commands.add_parser("export", help="write everything as CSV files in a zip to standard output; not encrypted")
    commands.add_parser("check-library", help="check the rules, workouts and drills without loading them")
    planning = commands.add_parser("plan", help="show the season plan, and what is still missing for it")
    planning.add_argument("--approve", action="store_true", help="accept the changes from new library files")
    commands.add_parser("set-password", help="replace a lost password")
    commands.add_parser("test-alert", help="send a test alert through ntfy")
    arguments = parser.parse_args()

    os.umask(0o077)
    logging.basicConfig(level=logging.INFO, format="%(levelname)s: %(message)s")
    config = Config.from_env()
    try:
        match arguments.command:
            case "serve":
                serve(config)
            case "init":
                init(config, ask_password)
                print("The storage passed every test. The database is ready.")
            case "address":
                print(what_to_enter(config))
            case "restore" if arguments.file is None:
                check_markers(config)
                for backup in list_backups(config):
                    print(f"{backup.path.name}  {backup.made_at.astimezone(home()):%a %Y-%m-%d %H:%M %Z}")
            case "restore":
                aside = restore(config, arguments.file)
                print("Restored. Start the server again. The devices will send their records again.")
                if aside is not None:
                    print(f"The previous database was kept in {aside}.")
            case "export":
                if sys.stdout.isatty():
                    raise Refused("Send the export to a file. See docs/operations.md.")
                export_beside_the_server(config, sys.stdout.buffer)
                print("The export is complete. The file is not encrypted.", file=sys.stderr)
            case "check-library":
                try:
                    library = read_library(config.library_dir)
                except Invalid as invalid:
                    raise Refused(f"The library is invalid.\n{invalid}") from None
                print(f"The library is valid. Rules: version {library.rules.version}.")
            case "plan" if arguments.approve:
                approve(config)
                print("The changed plan is approved. Start the server again.")
            case "plan":
                show(config, print)
            case "set-password":
                set_password(config, ask_password)
                print("The password was changed. Start the server again.")
            case "test-alert":
                if not notify(config, "This is a test alert."):
                    raise Refused("The alert was not sent. Check the ntfy settings in .env.")
                print("The test alert was sent.")
    except Refused as error:
        print(f"Refused: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
