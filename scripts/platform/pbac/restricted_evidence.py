"""Durable local evidence files; no credential/data logging and no overwrite."""
import json
import os
from pathlib import Path
import stat


def open_evidence_directory(path):
    path = Path(path)
    path.mkdir(mode=0o700, parents=True, exist_ok=True)
    descriptor = os.open(path, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
    try:
        info = os.fstat(descriptor)
        if info.st_uid != os.getuid() or stat.S_IMODE(info.st_mode) & 0o077:
            raise ValueError('Evidence directory must be owned by current user and mode 0700')
        return descriptor
    except BaseException:
        os.close(descriptor)
        raise


def write_evidence(path, document):
    """Validate before writing; pin directory to prevent final-component substitution."""
    path = Path(path)
    payload = (json.dumps(document, ensure_ascii=False, indent=2) + '\n').encode()
    directory = open_evidence_directory(path.parent)
    created = False
    try:
        descriptor = os.open(path.name, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW,
                             0o600, dir_fd=directory)
        created = True
        with os.fdopen(descriptor, 'wb') as stream:
            stream.write(payload)
            stream.flush()
            os.fsync(stream.fileno())
        os.fsync(directory)
    except BaseException:
        if created:
            os.unlink(path.name, dir_fd=directory)
        raise
    finally:
        os.close(directory)
