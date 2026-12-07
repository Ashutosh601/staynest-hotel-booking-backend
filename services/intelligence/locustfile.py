from locust import HttpUser, between, task


class AdvisoryUser(HttpUser):
    wait_time = between(0.05, 0.25)

    @task(3)
    def recommend(self):
        payload = {
            "candidates": [
                {
                    "room_id": "room-a",
                    "room_type": "standard",
                    "city": "Pune",
                    "nightly_price_minor": 7500,
                    "capacity": 2,
                    "amenities": ["wifi", "breakfast"],
                    "available": True,
                },
                {
                    "room_id": "room-b",
                    "room_type": "suite",
                    "city": "Pune",
                    "nightly_price_minor": 12000,
                    "capacity": 4,
                    "amenities": ["wifi", "pool"],
                    "available": True,
                },
            ],
            "preferences": {
                "city": "Pune",
                "budget_minor": 15000,
                "guests": 2,
                "preferred_amenities": ["wifi"],
            },
        }
        headers = {}
        token = __import__("os").getenv("STAYNEST_SERVICE_TOKEN")
        if token:
            headers["X-Service-Token"] = token
        self.client.post(
            "/api/v1/recommendations", json=payload, headers=headers, name="recommendations"
        )

    @task(1)
    def health(self):
        self.client.get("/api/v1/health/live", name="health-live")
