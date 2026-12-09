import http from "k6/http";
import { check, sleep } from "k6";

export const options = {
  stages: [
    { duration: "10s", target: 50 },
    { duration: "20s", target: 100 },
    { duration: "20s", target: 200 },
    { duration: "10s", target: 0 },
  ],
  thresholds: {
    http_req_duration: ["p(95)<150", "p(99)<400"],
    http_req_failed: ["rate<0.001"],
  },
};

const BASE_URL = __ENV.BASE_URL || "http://localhost:8080";
const QUERY_TERMS = [
  encodeURIComponent("phở"),
  encodeURIComponent("bún"),
  encodeURIComponent("cơm"),
  encodeURIComponent("trà"),
  encodeURIComponent("gà"),
  encodeURIComponent("bò"),
  encodeURIComponent("bánh"),
  encodeURIComponent("chả"),
];

export default function () {
  const query = QUERY_TERMS[Math.floor(Math.random() * QUERY_TERMS.length)];
  const res = http.get(`${BASE_URL}/api/foods/search?q=${query}`);
  check(res, {
    "GET /api/foods/search status is 200": (r) => r.status === 200,
    "GET /api/foods/search returns array": (r) => {
      try {
        const arr = JSON.parse(r.body);
        return Array.isArray(arr);
      } catch (e) {
        return false;
      }
    },
  });
  sleep(0.05);
}
