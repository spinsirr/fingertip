"""Package only the reviewed plugin files. Run with Python 3."""
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED

root = Path(__file__).resolve().parent
output = root / "dist" / "fingertip.zip"
output.parent.mkdir(exist_ok=True)
with ZipFile(output, "w", compression=ZIP_DEFLATED) as archive:
    for name in ["mcp.json", "plugin.json", "stdio.mjs", "assets/icon.svg", "skills/get-started/SKILL.md"]:
        archive.write(root / "plugin" / name, name)
    for name in ["LICENSE", "PRIVACY.md", "TERMS.md"]:
        archive.write(root.parent / name, name)
print(output)
