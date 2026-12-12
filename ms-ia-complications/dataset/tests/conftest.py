import sys
from pathlib import Path

# Rend `extract_dataset` importable depuis le dossier parent `dataset/`.
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
