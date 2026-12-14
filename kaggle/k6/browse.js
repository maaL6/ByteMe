// Luồng đọc: thực đơn, lọc danh mục, tìm kiếm, chi tiết món, xem giỏ. Không có login trong vòng lặp,
// để đo riêng năng lực tầng đọc (không bị BCrypt chiếm CPU).
import http from "k6/http";
import { check, sleep } from "k6";
import { BASE_URL, login, bearer, standardStages, thresholdsFor, SUMMARY_STATS } from "./lib.js";

export const options = {
  stages: standardStages(),
  thresholds: thresholdsFor(["foods", "category", "search", "detail", "cart"]),
  summaryTrendStats: SUMMARY_STATS,
};

const KEYWORDS = ["ph%E1%BB%9F", "c%C6%A1m", "b%C3%A1nh", "tr%C3%A0", "g%C3%A0"];

export function setup() {
  const res = login("an.customer@byteme.example", { ep: "setup" });
  return { token: res.status === 200 ? res.json("accessToken") : null };
}

export default function (data) {
  const ok = (r) => r.status === 200;
  check(http.get(`${BASE_URL}/api/foods`, { tags: { ep: "foods" } }), { foods: ok });
  const cat = 1 + Math.floor(Math.random() * 6);
  check(http.get(`${BASE_URL}/api/foods?categoryId=${cat}`, { tags: { ep: "category" } }), { category: ok });
  const kw = KEYWORDS[Math.floor(Math.random() * KEYWORDS.length)];
  check(http.get(`${BASE_URL}/api/foods/search?q=${kw}`, { tags: { ep: "search" } }), { search: ok });
  const id = 1 + Math.floor(Math.random() * 5);
  check(http.get(`${BASE_URL}/api/foods/${id}`, { tags: { ep: "detail" } }), { detail: ok });
  check(http.get(`${BASE_URL}/api/cart`, { headers: bearer(data.token), tags: { ep: "cart" } }), { cart: ok });
  sleep(0.1);
}
