"""Find the explicitly executing repository, never embed a workstation path."""
from pathlib import Path

def repository_root():
 candidates=[Path.cwd(),*Path.cwd().parents,Path(__file__).resolve().parent,*Path(__file__).resolve().parents]
 for root in candidates:
  if (root/'AGENTS.md').is_file() and (root/'scripts/platform/pbac/mysql_transaction.py').is_file():return root.resolve()
 raise ValueError('Explicit actual tiny-platform repository context required')
ROOT=repository_root()
