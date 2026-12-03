"""Build the reviewed local dev Liquibase entry point without connecting to a database."""

from hashlib import sha256
import os
from pathlib import Path
import stat
import tempfile
from xml.sax.saxutils import escape


DEPLOYMENT = Path(__file__).resolve().parent
PRIVATE = DEPLOYMENT.parents[2] / ".local" / DEPLOYMENT.name
INPUT_SHA256 = "f44a14e9802e42132e6744368fe8368cc788daeb83873f3ebab98c5d19d90af7"
OUTPUT_SHA256 = "ee9ab1ece10cf4dc1b2282130badd9db56843c190631259a0e83f26b1955ef1d"
SUBJECT_SHA256 = {
    "1298": "04f8996da763b7a969b1028ee3007569eaf3a635486ddab211d512c85b9df8fb",
    "1301": "b27c35c2508290b7c6e3aada6e835664cc84a56c24432c19616dc74d956c339f",
    "1302": "6021e2f1adf757719e052c6be53cb685ae82cb2fb2b1d8775e750d3435660474",
    "1304": "3200f603a2e6d68f7331f9b3158f2df75b664e084d5c878362ea8386960b5912",
}


def reviewed_bytes():
    directory = PRIVATE.lstat()
    if directory.st_uid != os.getuid() or directory.st_mode != (stat.S_IFDIR | 0o700):
        raise SystemExit("Expected an owner-only review directory (0700).")
    fd = os.open(PRIVATE / "reviewed-subjects.properties", os.O_RDONLY | os.O_NOFOLLOW)
    with os.fdopen(fd, "rb") as source:
        metadata = os.fstat(fd)
        if metadata.st_uid != os.getuid() or metadata.st_mode != (stat.S_IFREG | 0o600):
            raise SystemExit("Expected an owner-only reviewed input (0600).")
        data = source.read()
    if sha256(data).hexdigest() != INPUT_SHA256:
        raise SystemExit("Reviewed input digest mismatch.")
    return data


def build():
    properties = dict(line.split(b"=", 1) for line in reviewed_bytes().splitlines())
    xml = (DEPLOYMENT / "deployment.xml.template").read_text(encoding="utf-8")
    for user_id, expected in SUBJECT_SHA256.items():
        raw = properties.pop(f"oidc.review.{user_id}.subject".encode("ascii"))
        if sha256(raw).hexdigest() != expected:
            raise SystemExit(f"Reviewed subject digest mismatch for account {user_id}.")
        marker = f"@@SUB_{user_id}@@"
        if xml.count(marker) != 1:
            raise SystemExit(f"Expected exactly one subject for account {user_id}.")
        xml = xml.replace(marker, escape(raw.decode("ascii"), {'"': "&quot;"}))
    output = xml.encode("utf-8")
    if properties or sha256(output).hexdigest() != OUTPUT_SHA256:
        raise SystemExit("Reviewed deployment digest mismatch.")
    # Never briefly expose a partial changelog or follow an existing output symlink.
    fd, name = tempfile.mkstemp(dir=PRIVATE)
    try:
        with os.fdopen(fd, "wb") as target:
            target.write(output)
        os.replace(name, PRIVATE / "deployment.xml")
    finally:
        Path(name).unlink(missing_ok=True)
    print(f"deployment.xml SHA-256 {OUTPUT_SHA256}")


if __name__ == "__main__":
    build()
