"""The public Port19 narrated-blog corpus stays internally consistent and attributed."""
import copy
import importlib.util
import pathlib
import sys
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
CORPUS = ROOT / "benchmarks" / "port19_blog"


def load_validator():
    sys.dont_write_bytecode = True
    spec = importlib.util.spec_from_file_location("port19_blog_validate", CORPUS / "validate.py")
    module = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    spec.loader.exec_module(module)
    return module


class Port19BenchmarkTest(unittest.TestCase):
    def setUp(self):
        self.validator = load_validator()

    def test_corpus_manifest_files_and_checksums_validate(self):
        report = self.validator.validate(CORPUS)
        self.assertEqual(report["posts"], 4)
        self.assertEqual(report["transcripts"], 4)
        self.assertEqual(report["additional_transcripts"], 1)
        self.assertEqual(report["ids"], [
            "8bitdo-pro3", "defender-dominance-ani-cli-2027", "search-2026", "voice-ai",
        ])
        self.assertAlmostEqual(report["duration_seconds"], 1524.17, places=2)
        self.assertGreater(report["audio_bytes"], 10_000_000)

    def test_license_and_attribution_are_cc_by_sa_4(self):
        manifest = self.validator.load_manifest(CORPUS)
        self.assertEqual(manifest["license"]["spdx"], "CC-BY-SA-4.0")
        self.assertEqual(manifest["attribution"]["author"], "Port19")
        self.assertIn("issues/4#issuecomment-7872306657", manifest["attribution"]["license_offer"])
        self.assertTrue((CORPUS / manifest["license"]["file"]).read_text(encoding="utf-8").startswith(
            "Attribution-ShareAlike 4.0 International"))

    def test_buggy_phone_transcript_is_a_separate_failing_output(self):
        manifest = self.validator.load_manifest(CORPUS)
        defender = next(post for post in manifest["posts"]
                        if post["id"] == "defender-dominance-ani-cli-2027")
        extras = defender["additional_transcripts"]
        self.assertEqual(len(extras), 1)
        extra = extras[0]
        self.assertEqual(extra["id"], "buggy-phone-transcript")
        self.assertEqual(extra["kind"], "failing-output")
        self.assertNotEqual(extra["path"], defender["transcript"]["path"])
        self.assertEqual(extra["model"], "Moondream Parakeet Ultra Q8_0")
        self.assertEqual(extra["app_version"], "Utterlane v2.5.2")
        self.assertIn("Motorola Edge 50 Pro", extra["device"])
        self.assertNotEqual(
            self.validator.sha256(CORPUS / extra["path"]),
            self.validator.sha256(CORPUS / defender["transcript"]["path"]),
        )

    def test_tampered_reference_checksum_is_rejected(self):
        manifest = copy.deepcopy(self.validator.load_manifest(CORPUS))
        manifest["posts"][0]["transcript"]["sha256"] = "0" * 64
        with self.assertRaisesRegex(self.validator.ValidationError, "SHA-256 mismatch"):
            self.validator.validate(CORPUS, manifest=manifest)

    def test_reference_cannot_alias_failing_transcript(self):
        manifest = copy.deepcopy(self.validator.load_manifest(CORPUS))
        defender = next(post for post in manifest["posts"]
                        if post["id"] == "defender-dominance-ani-cli-2027")
        extra = defender["additional_transcripts"][0]
        extra["path"] = defender["transcript"]["path"]
        extra["bytes"] = defender["transcript"]["bytes"]
        extra["sha256"] = defender["transcript"]["sha256"]
        with self.assertRaisesRegex(self.validator.ValidationError, "must not replace"):
            self.validator.validate(CORPUS, manifest=manifest)


if __name__ == "__main__":
    unittest.main()
