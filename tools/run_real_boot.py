"""Local boot diagnostic launcher. Does not download or upload game files."""
import argparse
import datetime
import os
from pathlib import Path
import subprocess
import sys
import venv

ROOT = Path(__file__).resolve().parents[1]

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("game_root", nargs="?", type=Path)
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()
    if args.self_test and args.game_root:
        parser.error("Choose self-test or game directory")
    if not args.self_test:
        game = args.game_root
        if game is None:
            default = ROOT / "game-data"
            if (default / "exefs").is_dir() and (default / "romfs").is_dir():
                game = default
            else:
                value = input("Enter the folder containing exefs and romfs: ").strip().strip('"')
                if not value:
                    print("No game directory supplied.")
                    return 2
                game = Path(value)
        game = game.resolve()
        if not (game / "exefs").is_dir() or not (game / "romfs").is_dir():
            print("Missing exefs or romfs. Use legally accessible, unpacked game files.")
            return 2
    env = ROOT / ".boot-venv"
    python = env / ("Scripts/python.exe" if os.name == "nt" else "bin/python")
    if not python.is_file():
        venv.EnvBuilder(with_pip=True).create(env)
    check = subprocess.run([str(python), "-c",
        "from importlib.metadata import version; assert version('unicorn') == '2.1.4' and version('lz4') == '4.4.4'"],
        capture_output=True)
    if check.returncode:
        print("Installing pinned runtime dependencies (internet required).", flush=True)
        subprocess.check_call([str(python), "-m", "pip", "install", "-r",
                               str(ROOT / "tools" / "requirements-cpu-probe.txt")])
    reports = ROOT / "boot-reports"
    reports.mkdir(exist_ok=True)
    stamp = datetime.datetime.now().strftime("%Y%m%d-%H%M%S-%f")
    output = reports / ("boot-" + stamp + ".json")
    command = [str(python), str(ROOT / "tools" / "real_boot.py")]
    if args.self_test:
        command += ["--self-test"]
    else:
        command += ["--exefs", str(game / "exefs"), "--romfs", str(game / "romfs")]
    result = subprocess.run(command + ["--out", str(output)], cwd=ROOT)
    if output.is_file():
        print("\nReport:", output)
        print("Only diagnostics were run; this is not a playable game build.")
    return result.returncode

if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, subprocess.SubprocessError) as exc:
        print("Launcher error:", exc, file=sys.stderr)
        sys.exit(1)
