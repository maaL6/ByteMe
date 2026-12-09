import http from "k6/http";
import { check, sleep } from "k6";

export const options = {
  stages: [
    { duration: "10s", target: 20 },
    { duration: "20s", target: 50 },
    { duration: "20s", target: 100 },
    { duration: "10s", target: 0 },
  ],
  thresholds: {
    http_req_duration: ["p(95)<300", "p(99)<600"],
    http_req_failed: ["rate<0.01"],
  },
};

const BASE_URL = __ENV.BASE_URL || "http://localhost:8080";

export function setup() {
  const resEmp = http.post(
    `${BASE_URL}/api/auth/token`,
    JSON.stringify({
      email: "huong.employee@byteme.example",
      password: "ByteMeDemo!2026",
    }),
    { headers: { "Content-Type": "application/json" } }
  );
  const empToken = resEmp.status === 200 ? JSON.parse(resEmp.body).accessToken : null;

  const resCust = http.post(
    `${BASE_URL}/api/auth/token`,
    JSON.stringify({
      email: "an.customer@byteme.example",
      password: "ByteMeDemo!2026",
    }),
    { headers: { "Content-Type": "application/json" } }
  );
  const custToken = resCust.status === 200 ? JSON.parse(resCust.body).accessToken : null;

  return { empToken, custToken };
}

export default function (data) {
  const token = __VU % 2 === 0 ? data.empToken : data.custToken;
  const headers = {
    "Content-Type": "application/json",
    Authorization: `Bearer ${token}`,
  };

  const res = http.get(`${BASE_URL}/api/orders?page=0&size=20`, { headers });
  check(res, {
    "GET /api/orders status is 200": (r) => r.status === 200,
    "GET /api/orders returns page": (r) => {
      try {
        const body = JSON.parse(r.body);
        return body.content !== undefined && Array.isArray(body.content);
      } catch (e) {
        return false;
      }
    },
  });

  sleep(0.05);
}
