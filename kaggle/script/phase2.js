import http from 'k6/http';
import exec from 'k6/execution';
import { sleep } from 'k6';
import { Trend } from 'k6/metrics';

const base = __ENV.BASE_URL;
const workload = __ENV.WORKLOAD;
const sessions = JSON.parse(open(__ENV.SESSIONS_FILE));
const latency = new Trend('benchmark_latency_ms', true);
const elapsed = new Trend('benchmark_elapsed_ms', true);
const duration = Number(__ENV.DURATION_SECONDS);
const checkoutVus = Number(__ENV.CHECKOUT_VUS);
const checkoutDelayMs = 1000;
const rates = { read: 50, login: 50, mixed: 30 };
const json = { 'Content-Type': 'application/json' };
const order = { orderType: 'DINE_IN', tableNumber: 'B01', paymentMethod: 'CASH' };

export const options = {
  discardResponseBodies: true,
  scenarios: {
    [workload]: workload === 'checkout'
      ? { executor: 'per-vu-iterations', vus: checkoutVus, iterations: 1, maxDuration: '60s' }
      : {
          executor: 'constant-arrival-rate', rate: rates[workload], timeUnit: '1s',
          duration: `${duration}s`, preAllocatedVUs: 16, maxVUs: 64, gracefulStop: '15s',
        },
  },
};

function request(operation, path, expected, input, token, allowStockConflict = false) {
  const headers = token ? { ...json, Authorization: `Bearer ${token}` } : json;
  const response = http.request(input ? 'POST' : 'GET', base + path, input ? JSON.stringify(input) : null, {
    headers, redirects: 0, timeout: '10s', tags: { name: operation },
    responseType: allowStockConflict ? 'text' : 'none',
  });
  let outcome = 'error';
  if (response.status === expected) {
    outcome = 'ok';
  } else if (allowStockConflict && response.status === 409) {
    try {
      if (response.json('code') === 'INSUFFICIENT_STOCK') outcome = 'stock_conflict';
    } catch (_) {
      // A malformed body remains a request error.
    }
  }
  const tags = { operation, outcome, status_code: String(response.status) };
  latency.add(response.timings.duration, tags);
  const delay = workload === 'checkout' ? checkoutDelayMs : 0;
  elapsed.add(Date.now() - exec.scenario.startTime - delay);
  return outcome;
}

function menu() {
  request('menu', '/api/foods?categoryId=1', 200);
}

function search() {
  request('search', '/api/foods/search?q=Noodle', 200);
}

function listOrders() {
  request('list_orders', '/api/orders?status=PENDING&orderType=DINE_IN&page=0&size=20', 200,
    null, sessions.employee);
}

function login() {
  const user = 65 + (exec.scenario.iterationInTest % 192);
  request('login', '/api/auth/token', 200,
    { email: `bench${user}@byteme.example`, password: sessions.password });
}

export default function () {
  const iteration = exec.scenario.iterationInTest;
  if (workload === 'checkout') {
    const waitMs = exec.scenario.startTime + checkoutDelayMs - Date.now();
    if (waitMs > 0) sleep(waitMs / 1000);
    request('checkout', '/api/orders', 201, order, sessions.customers[exec.vu.idInTest - 1], true);
  } else if (workload === 'login') {
    login();
  } else if (workload === 'read') {
    [menu, search, listOrders][iteration % 3]();
  } else {
    const step = iteration % 10;
    if (step < 4) menu();
    else if (step < 6) search();
    else if (step < 8) listOrders();
    else if (step === 8) login();
    else {
      const token = sessions.customers[exec.vu.idInTest - 1];
      if (request('add_to_cart', '/api/cart/items', 200, { foodId: 2, quantity: 1 }, token) === 'ok') {
        request('checkout', '/api/orders', 201, order, token);
      }
    }
  }
}
