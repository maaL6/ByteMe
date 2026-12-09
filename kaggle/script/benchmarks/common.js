import http from "k6/http";

export const BASE_URL = __ENV.BASE_URL || "http://localhost:8080";

export const JSON_HEADERS = {
  "Content-Type": "application/json",
};

export function authHeaders(token) {
  return {
    "Content-Type": "application/json",
    Authorization: `Bearer ${token}`,
  };
}

export function login(email, password = "ByteMeDemo!2026") {
  const payload = JSON.stringify({ email, password });
  const res = http.post(`${BASE_URL}/api/auth/token`, payload, {
    headers: JSON_HEADERS,
  });
  if (res.status === 200) {
    const body = JSON.parse(res.body);
    return body.accessToken;
  }
  return null;
}

export function getTokens() {
  const adminToken = login("admin@byteme.example");
  const customerTokenAn = login("an.customer@byteme.example");
  const customerTokenBinh = login("binh.customer@byteme.example");
  const customerTokenChi = login("chi.customer@byteme.example");
  return {
    adminToken,
    customerTokenAn,
    customerTokenBinh,
    customerTokenChi,
  };
}
