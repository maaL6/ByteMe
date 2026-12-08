// Giống phase1-mixed nhưng mỗi vòng lặp đăng nhập bằng MỘT KHÁCH KHÁC NHAU (ngẫu nhiên trong
// BENCH_USERS tài khoản). Dùng để kiểm tra trung thực các cải tiến login: cache chỉ giúp khi
// cùng một thông tin đăng nhập lặp lại, còn ở đây gần như mọi lượt đều phải băm BCrypt.
import http from "k6/http";
import { check, sleep } from "k6";
import { BASE_URL, login, bearer, benchEmail, BENCH_USERS, standardStages, thresholdsFor, SUMMARY_STATS } from "./lib.js";

export const options = {
  stages: standardStages(),
  thresholds: thresholdsFor(["foods", "search", "cart", "login"]),
  summaryTrendStats: SUMMARY_STATS,
};

export function setup() {
  const res = login("an.customer@byteme.example", { ep: "setup" });
  return { token: res.status === 200 ? res.json("accessToken") : null };
}

export default function (data) {
  const ok = (r) => r.status === 200;
  check(http.get(`${BASE_URL}/api/foods`, { tags: { ep: "foods" } }), { foods: ok });
  check(http.get(`${BASE_URL}/api/foods/search?q=ph%E1%BB%9F`, { tags: { ep: "search" } }), { search: ok });
  check(http.get(`${BASE_URL}/api/cart`, { headers: bearer(data.token), tags: { ep: "cart" } }), { cart: ok });
  const n = 1 + Math.floor(Math.random() * BENCH_USERS);
  check(login(benchEmail(n)), { login: ok });
  sleep(0.1);
}
