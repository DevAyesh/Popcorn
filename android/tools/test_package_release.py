"""Exercise release safety gates without creating or using any real key."""
import base64
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile
import unittest


SCRIPT = Path(__file__).with_name("package_release.sh").resolve()
CERTIFICATE = b"stub-public-certificate"
FINGERPRINT = hashlib.sha256(CERTIFICATE).hexdigest()
APK = b"stub unsigned APK"


class ReleasePackageTest(unittest.TestCase):
    def setUp(self):
        self.scratch = tempfile.TemporaryDirectory()
        self.addCleanup(self.scratch.cleanup)
        self.root = Path(self.scratch.name)
        self.tools = self.root / "tools"
        self.tools.mkdir()
        self.output = self.root / "dist"
        self.apks = self.root / "unsigned.apk"
        self.apks.write_bytes(APK)
        self.notes = self.root / "notes.md"
        self.notes.write_text("Test release notes\n")
        self.env = {
            **os.environ,
            "PATH": f"{self.tools}:{os.environ['PATH']}",
            "RUNNER_TEMP": str(self.root),
            "ACTION_LOG": str(self.root / "sign-called"),
            "POPCORN_ANDROID_LAST_DISTRIBUTED_VERSION_CODE": "12",
            "POPCORN_ANDROID_RELEASE_CERT_SHA256": FINGERPRINT,
            "ANDROID_KEYSTORE_BASE64": base64.b64encode(b"stub-private-material").decode(),
            "ANDROID_KEYSTORE_PASSWORD": "fake-store-password",
            "ANDROID_KEY_ALIAS": "fake-key-alias",
            "ANDROID_KEY_PASSWORD": "fake-key-password",
            "TEST_SIGNER": FINGERPRINT,
            "TEST_SIGNER_COUNT": "1",
            "TEST_VERSION": "13",
            "TEST_DEBUGGABLE": "0",
            "TEST_ALREADY_SIGNED": "0",
            "TEST_APP_ID": "io.github.devayesh.popcorn",
        }
        self.tool("aapt2", """printf "package: name='%s' versionCode='%s' versionName='3.1.1' compileSdkVersion='35'\\n" "$TEST_APP_ID" "$TEST_VERSION"
if [[ "$TEST_DEBUGGABLE" == 1 ]]; then echo application-debuggable; fi
""")
        self.tool("keytool", """[[ "$*" == *'-storepass:env ANDROID_KEYSTORE_PASSWORD'* ]]
[[ "$ANDROID_KEYSTORE_PASSWORD" == "fake-store-password" ]]
printf 'stub-public-certificate' > "${@: -1}"
""")
        self.tool("zipalign", """[[ "$*" == *'-P 16'* ]]
if [[ "$1" != "-c" ]]; then cp "${@: -2:1}" "${@: -1}"; fi
""")
        self.tool("apksigner", """case "$1" in
  verify)
    if [[ "${@: -1}" == */unsigned.apk ]]; then
      [[ "$TEST_ALREADY_SIGNED" == 1 ]]
    else
      for ((i = 1; i <= TEST_SIGNER_COUNT; i++)); do
        echo "Signer #$i certificate SHA-256 digest: $TEST_SIGNER"
      done
    fi ;;
  sign)
    [[ "$*" == *'--ks-pass env:ANDROID_KEYSTORE_PASSWORD'* ]]
    [[ "$*" == *'--key-pass env:ANDROID_KEY_PASSWORD'* ]]
    [[ -z "${ANDROID_KEYSTORE_BASE64:-}" ]]
    [[ "$ANDROID_KEY_PASSWORD" == "fake-key-password" ]]
    touch "$ACTION_LOG"
    cp "${@: -1}" "${@: -2:1}"
    ;;
  *) exit 3 ;;
esac
""")

    def tool(self, name, body):
        path = self.tools / name
        path.write_text("#!/usr/bin/env bash\nset -euo pipefail\n" + body)
        path.chmod(0o700)

    def run_release(self, **env):
        result = subprocess.run(
            ["bash", str(SCRIPT), str(self.tools), str(self.apks), str(self.notes), str(self.output)],
            env={**self.env, **env},
            text=True, capture_output=True, timeout=30,
        )
        self.assertFalse(list(self.root.glob("popcorn-release.*")), "Signing temporary directory was left behind")
        combined = result.stdout + result.stderr
        for secret in ("stub-private-material", "fake-store-password", "fake-key-alias", "fake-key-password",
                       self.env["ANDROID_KEYSTORE_BASE64"]):
            self.assertNotIn(secret, combined)
        return result

    def test_valid_artifact_metadata_and_checksum(self):
        result = self.run_release()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual({p.name for p in self.output.iterdir()},
                         {"popcorn-android-release.apk", "SHA256SUMS.txt", "release-metadata.txt", "RELEASE-NOTES.md"})
        self.assertIn("versionCode=13\n", (self.output / "release-metadata.txt").read_text())
        self.assertIn(FINGERPRINT, (self.output / "release-metadata.txt").read_text())
        self.assertEqual(
            (self.output / "SHA256SUMS.txt").read_text(),
            f"{hashlib.sha256(APK).hexdigest()}  popcorn-android-release.apk\n",
        )

    def test_old_or_reused_version_never_signs(self):
        for version in ("12", "11", "2100000001"):
            with self.subTest(version=version):
                result = self.run_release(TEST_VERSION=version)
                self.assertIn("versionCode", result.stderr)
                self.assertNotEqual(result.returncode, 0)
                self.assertFalse((self.root / "sign-called").exists())

    def test_missing_floor_or_key_never_signs(self):
        self.assertNotEqual(self.run_release(POPCORN_ANDROID_LAST_DISTRIBUTED_VERSION_CODE="").returncode, 0)
        self.assertNotEqual(self.run_release(POPCORN_ANDROID_LAST_DISTRIBUTED_VERSION_CODE="0").returncode, 0)
        self.assertIn("Missing protected setting", self.run_release(ANDROID_KEYSTORE_BASE64="").stderr)
        self.assertFalse((self.root / "sign-called").exists())

    def test_rejects_debuggable_wrong_app_and_signed_inputs(self):
        self.assertIn("debuggable", self.run_release(TEST_DEBUGGABLE="1").stderr)
        self.assertIn("application ID", self.run_release(TEST_APP_ID="io.github.wrong.app").stderr)
        self.assertIn("already signed", self.run_release(TEST_ALREADY_SIGNED="1").stderr)
        self.assertFalse((self.root / "sign-called").exists())

    def test_wrong_pinned_certificate_blocks_before_sign(self):
        result = self.run_release(POPCORN_ANDROID_RELEASE_CERT_SHA256="0" * 64)
        self.assertIn("does not match the pinned", result.stderr)
        self.assertNotEqual(result.returncode, 0)
        self.assertFalse((self.root / "sign-called").exists())
        self.assertFalse(self.output.exists())

    def test_unexpected_output_signer_never_packages_an_apk(self):
        for env in ({"TEST_SIGNER": "0" * 64}, {"TEST_SIGNER_COUNT": "0"}, {"TEST_SIGNER_COUNT": "2"}):
            with self.subTest(env=env):
                result = self.run_release(**env)
                self.assertIn("expected release signer", result.stderr)
                self.assertNotEqual(result.returncode, 0)
                self.assertTrue((self.root / "sign-called").exists())
                self.assertFalse(self.output.exists())


if __name__ == "__main__":
    unittest.main()
