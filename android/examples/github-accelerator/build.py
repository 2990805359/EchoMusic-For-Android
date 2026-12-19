"""Build an importable archive, without an outer folder."""
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile

here = Path(__file__).resolve().parent
target = here.parents[1] / "app/src/main/assets/github-accelerator.zip"
with ZipFile(target, "w", compression=ZIP_DEFLATED) as bundle:
    for name in ("manifest.json", "index.js", "mirrors.generated.json", "LICENSE", "NOTICE", "README.md"):
        bundle.write(here / name, name)
