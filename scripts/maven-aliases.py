"""Gradle caches artifacts under 'name' but resolves Maven files by 'url'."""
import json
from pathlib import Path
import sys

for module in Path(sys.argv[1]).rglob("*.module"):
    for variant in json.loads(module.read_text())["variants"]:
        for artifact in variant.get("files", []):
            name, url = artifact["name"], artifact["url"]
            if name == url or not (module.parent / name).is_file():
                continue
            if Path(url).name != url or Path(name).name != name:
                raise ValueError(f"Unexpected artifact path in {module}")
            alias = module.parent / url
            if not alias.exists():
                alias.symlink_to(name)
