// Luồng ghi: mỗi VU là một khách riêng (cust<VU>), lặp: thêm 1 món "hot" (id 1) + 1 món ngẫu nhiên
// vào giỏ rồi đặt đơn. Mọi checkout cùng tranh khóa hàng foods#1 -> đo chi phí tuần tự hóa của
// bản sửa nhất quán (Người 3) và các cải tiến luồng ghi.
import http from "k6/http";
import { check, sleep } from "k6";
import { BASE_URL, PASSWORD, JSON_HEADERS, bearer, benchEmail, standardStages, thresholdsFor, SUMMARY_STATS } from "./lib.js";

const STAGES = standardStages();
const MAX_VUS = Math.max(...STAGES.map((s) => s.target));

export const options = {
  stages: STAGES,
  thresholds: thresholdsFor(["add", "order"]),
  summaryTrendStats: SUMMARY_STATS,
  // Đăng nhập trước cho mọi VU trong setup (không tính vào số đo): BCrypt của 500 lượt login
  // sẽ chiếm phần lớn CPU nếu để trong vòng lặp và che mất chi phí thật của luồng ghi.
  setupTimeout: "300s",
};

export function setup() {
  // Lô nhỏ + thử lại khi 503: bulkhead BCrypt (ADR-04) chỉ cho vài phép băm song song và trả 503 khi
  // phải chờ quá lâu. Mọi VU phải có token, nếu không số đo checkout sẽ thiếu tải.
  const tokens = new Array(MAX_VUS).fill(null);
  for (let attempt = 0; attempt < 20 && tokens.some((t) => t === null); attempt++) {
    const missing = [];
    tokens.forEach((t, i) => { if (t === null) missing.push(i + 1); });
    for (let start = 0; start < missing.length; start += 4) {
      const chunk = missing.slice(start, start + 4);
      const responses = http.batch(chunk.map((n) => ["POST", `${BASE_URL}/api/auth/token`,
        JSON.stringify({ email: benchEmail(n), password: PASSWORD }), { headers: JSON_HEADERS, tags: { ep: "setup" } }]));
      responses.forEach((r, j) => { if (r.status === 200) tokens[chunk[j] - 1] = r.json("accessToken"); });
    }
    if (tokens.some((t) => t === null)) sleep(1);
  }
  const missingCount = tokens.filter((t) => t === null).length;
  if (missingCount > 0) throw new Error(`setup: ${missingCount} VU không lấy được token`);
  return { tokens };
}

function tokenFor(data, vu) {
  return data.tokens[(vu - 1) % data.tokens.length];
}

const HOT = 1;
const OTHERS = [2, 3, 4, 5, 7, 8, 9];
const ORDER = JSON.stringify({ orderType: "DINE_IN", tableNumber: "B05", paymentMethod: "CASH" });

export default function (data) {
  const token = tokenFor(data, __VU);
  if (!token) { sleep(1); return; }
  const h = bearer(token);
  const add = (foodId) => http.post(`${BASE_URL}/api/cart/items`, JSON.stringify({ foodId, quantity: 1 }),
    { headers: h, tags: { ep: "add" } });
  check(add(HOT), { add: (r) => r.status === 200 || r.status === 201 });
  check(add(OTHERS[Math.floor(Math.random() * OTHERS.length)]), { add: (r) => r.status === 200 || r.status === 201 });
  const res = http.post(`${BASE_URL}/api/orders`, ORDER, { headers: h, tags: { ep: "order" } });
  check(res, { order: (r) => r.status === 201 });
  sleep(0.1);
}
