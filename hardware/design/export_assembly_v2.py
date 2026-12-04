from __future__ import annotations

from pathlib import Path

import trimesh

from render_v2 import build_assembly


ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "outputs_v2" / "assembly_preview.glb"


def main():
    pieces = build_assembly()
    pieces.pop("phone", None)
    scene = trimesh.Scene()
    for name, mesh in pieces.items():
        scene.add_geometry(mesh, node_name=name, geom_name=name)
    scene.export(OUT, file_type="glb")
    print(OUT)


if __name__ == "__main__":
    main()
