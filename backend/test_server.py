import io
import os
import tempfile
import unittest
from pathlib import Path

TEST_DATA = tempfile.TemporaryDirectory(prefix="tiktokd-backend-tests-")
os.environ["TIKTOKD_DATA_DIR"] = TEST_DATA.name
os.environ.pop("DATABASE_URL", None)
os.environ.pop("REDIS_URL", None)
for key in ("S3_BUCKET", "S3_ACCESS_KEY_ID", "S3_SECRET_ACCESS_KEY", "S3_PUBLIC_BASE_URL", "S3_ENDPOINT_URL"):
    os.environ.pop(key, None)

import server


class BackendVideoTests(unittest.TestCase):
    def setUp(self):
        server.app.config["TESTING"] = True
        with server.app.app_context():
            server.db.session.remove()
            server.db.drop_all()
            server.db.create_all()
        server.UPLOAD_DIR.mkdir(parents=True, exist_ok=True)
        for item in server.UPLOAD_DIR.iterdir():
            if item.is_file():
                item.unlink()
        self.client = server.app.test_client()

    def register(self, username):
        response = self.client.post("/register", json={
            "username": username,
            "email": username + "@example.test",
            "password": "test-password-123"
        })
        self.assertEqual(response.status_code, 201, response.get_json())
        return response.get_json()

    def test_health_and_firebase_free_status(self):
        response = self.client.get("/health")
        self.assertEqual(response.status_code, 200, response.get_json())
        self.assertTrue(response.get_json()["success"])
        self.assertFalse(response.get_json()["firebase"])

    def test_video_upload_is_visible_in_feed_and_file_is_served(self):
        account = self.register("creator")
        response = self.client.post(
            "/videos",
            headers={"Authorization": "Bearer " + account["token"]},
            data={
                "caption": "Test gameplay clip",
                "video": (io.BytesIO(b"sample-video-bytes"), "sample.mp4")
            },
            content_type="multipart/form-data"
        )
        self.assertEqual(response.status_code, 201, response.get_json())
        video = response.get_json()["video"]
        self.assertEqual(video["caption"], "Test gameplay clip")
        self.assertTrue((server.UPLOAD_DIR / Path(video["video_url"]).name).is_file())

        feed = self.client.get("/feed").get_json()["videos"]
        self.assertEqual(len(feed), 1)
        self.assertEqual(feed[0]["id"], video["id"])

    def test_following_feed_filters_to_followed_creators(self):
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
