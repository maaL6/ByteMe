import http from "k6/http";
import { check, sleep } from "k6";

export const options = {
  stages: [
    { duration: "10s", target: 2 },
    { duration: "15s", target: 5 },
    { duration: "15s", target: 10 },
    { duration: "15s", target: 20 },
    { duration: "5s", target: 0 },
  ],
  thresholds: {
    http_req_failed: ["rate<0.01"],
  },
};

const BASE_URL = __ENV.BASE_URL || "http://localhost:8080";
const USERS = [
  "an.customer@byteme.example",
  "binh.customer@byteme.example",
  "chi.customer@byteme.example",
];

export default function () {
  const email = USERS[Math.floor(Math.random() * USERS.length)];
  const payload = JSON.stringify({
    email: email,
    password: "ByteMeDemo!2026",
  });

  const res = http.post(`${BASE_URL}/api/auth/token`, payload, {
    headers: { "Content-Type": "application/json" },
  });

  check(res, {
    "POST /api/auth/token status is 200": (r) => r.status === 200,
    "POST /api/auth/token returned access token": (r) => {
      try {
        const body = JSON.parse(r.body);
        return body.accessToken !== undefined && body.tokenType === "Bearer";
      } catch (e) {
        return false;
      }
    },
  });

  sleep(0.05);
}
