import io
import os
import tempfile
import unittest
from pathlib import Path

TEST_ROOT = tempfile.TemporaryDirectory(prefix="tiktokd-tests-")
os.environ["TIKTOKD_DB_PATH"] = str(Path(TEST_ROOT.name) / "initial.db")
os.environ["TIKTOKD_UPLOAD_DIR"] = str(Path(TEST_ROOT.name) / "initial-uploads")

import server


class VideoApiTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="tiktokd-case-")
        server.DB_PATH = Path(self.temp.name) / "test.db"
        server.UPLOAD_DIR = Path(self.temp.name) / "uploads"
        server.UPLOAD_DIR.mkdir(parents=True, exist_ok=True)
        server.init_db()
        self.client = server.app.test_client()

    def tearDown(self):
        self.temp.cleanup()

    def register(self, username):
        response = self.client.post("/register", json={
            "username": username,
            "email": username + "@example.test",
            "password": "test-password-123"
        })
        self.assertEqual(response.status_code, 201, response.get_json())
        return response.get_json()

    def test_health_reports_firebase_free_backend(self):
        response = self.client.get("/health")
        self.assertEqual(response.status_code, 200)
        self.assertFalse(response.get_json()["firebase"])

    def test_authenticated_video_upload_appears_in_feed(self):
        account = self.register("creator")
        response = self.client.post(
            "/videos",
            headers={"Authorization": "Bearer " + account["token"]},
            data={
                "caption": "Test clip",
                "video": (io.BytesIO(b"sample-video-bytes"), "sample.mp4")
            },
            content_type="multipart/form-data"
        )
        self.assertEqual(response.status_code, 201, response.get_json())
        uploaded = response.get_json()["video"]
        self.assertEqual(uploaded["caption"], "Test clip")
        self.assertTrue((server.UPLOAD_DIR / Path(uploaded["video_url"]).name).is_file())

        feed = self.client.get("/feed").get_json()["videos"]
        self.assertEqual(len(feed), 1)
        self.assertEqual(feed[0]["id"], uploaded["id"])

    def test_following_feed_only_shows_followed_creators(self):
        creator = self.register("creator")
        viewer = self.register("viewer")
        self.client.post(
            "/videos",
            headers={"Authorization": "Bearer " + creator["token"]},
            data={
                "caption": "Creator clip",
                "video": (io.BytesIO(b"sample-video-bytes"), "creator.mp4")
            },
            content_type="multipart/form-data"
        )
        follow = self.client.post(
            "/follow/" + str(creator["user"]["id"]),
            headers={"Authorization": "Bearer " + viewer["token"]},
            json={}
        )
        self.assertEqual(follow.status_code, 200, follow.get_json())

        feed = self.client.get(
            "/feed?following=1",
            headers={"Authorization": "Bearer " + viewer["token"]}
        ).get_json()["videos"]
        self.assertEqual(len(feed), 1)
        self.assertEqual(feed[0]["username"], "creator")


if __name__ == "__main__":
    unittest.main()
