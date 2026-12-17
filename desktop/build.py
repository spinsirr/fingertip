"""Package only the reviewed plugin files. Run with Python 3."""
import json
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED

root = Path(__file__).resolve().parent
output = root / "dist" / "fingertip.zip"
output.parent.mkdir(exist_ok=True)
with ZipFile(output, "w", compression=ZIP_DEFLATED) as archive:
    for name in ["mcp.json", "plugin.json", "stdio.mjs", "rpc.mjs", "transport.mjs", "cli.mjs", "pairing.mjs", "spake.mjs", "assets/icon.svg", "skills/get-started/SKILL.md"]:
        archive.write(root / "plugin" / name, name)
    packages = json.loads((root / "package-lock.json").read_text())["packages"]
    for package in ("curves", "hashes"):
        folder = f"node_modules/@noble/{package}"
        base = root / folder
        if json.loads((base / "package.json").read_text())["version"] != packages[folder]["version"]:
            raise ValueError("Run npm ci --prefix desktop before packaging")
        for path in [base / "package.json", base / "LICENSE", *sorted(base.glob("*.js")), *sorted(base.glob("abstract/*.js"))]:
            archive.write(path, path.relative_to(root).as_posix())
    for name in ["LICENSE", "PRIVACY.md", "TERMS.md"]:
        archive.write(root.parent / name, name)
print(output)
