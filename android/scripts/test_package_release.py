import unittest

from package_release import APPLICATION_ID, feed_plan, signer_digest


class SignerOutputTests(unittest.TestCase):
    def test_stable_and_new_build_tools_output(self):
        digest = "ab" * 32
        for label in ("Signer #1", "Signer #1:", "V2 Signer:", "V3 Signer:"):
            with self.subTest(label=label):
                self.assertEqual(digest, signer_digest(f"{label} certificate SHA-256 digest: {digest}\n"))
        colon_hex = ":".join(["AB"] * 32)
        self.assertEqual(digest, signer_digest(f"Signer #1 certificate SHA-256 digest: {colon_hex}\r\n"))

    def test_matching_scheme_receipts_are_consistent(self):
        digest = "12" * 32
        self.assertEqual(digest, signer_digest(
            f"V2 Signer: certificate SHA-256 digest: {digest}\n"
            f"V3 Signer: certificate SHA-256 digest: {digest}\n"))

    def test_missing_malformed_or_conflicting_certificates_fail(self):
        for text in ("", "Signer #1 certificate SHA-1 digest: " + "ab" * 20,
                     "Signer #1 certificate SHA-256 digest: deadbeef",
                     "Signer #1 certificate SHA-256 digest: " + "ab" * 32 + "\n"
                     "Signer #2 certificate SHA-256 digest: " + "cd" * 32):
            with self.subTest(text=text), self.assertRaises(ValueError):
                signer_digest(text)


class FeedPlanTests(unittest.TestCase):
    PREVIOUS = "org.example.previous"

    def test_the_app_publishes_only_to_the_feed_named_for_its_id(self):
        self.assertEqual((APPLICATION_ID + ".json", False), feed_plan(APPLICATION_ID, 42))
        for name in (self.PREVIOUS, "", APPLICATION_ID + ".debug"):
            with self.subTest(name=name), self.assertRaises(ValueError):
                feed_plan(name, 42)
        with self.assertRaises(ValueError):
            feed_plan(APPLICATION_ID, 42, replaces_build=40)

    def test_a_hand_over_build_is_the_only_thing_published_to_the_previous_feed(self):
        self.assertEqual(("android.json", True), feed_plan(self.PREVIOUS, 41, self.PREVIOUS, 40))
        for package_name, build, previous, replaced in (
                (APPLICATION_ID, 41, self.PREVIOUS, 40),      # the new app is not a hand-over
                (self.PREVIOUS, 41, APPLICATION_ID, 40),      # the previous ID cannot be the current one
                (APPLICATION_ID, 41, APPLICATION_ID, 40),
                (self.PREVIOUS, 40, self.PREVIOUS, 40),       # installed copies would not see it as newer
                (self.PREVIOUS, 39, self.PREVIOUS, 40),
                (self.PREVIOUS, 41, self.PREVIOUS, None)):    # the replaced build must be stated
            with self.subTest(package=package_name, build=build), self.assertRaises(ValueError):
                feed_plan(package_name, build, previous, replaced)


if __name__ == "__main__":
    unittest.main()
