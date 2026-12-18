import assert from 'node:assert/strict';
import { test } from 'node:test';
import { ApiError } from '../src/lib/api-client.ts';
import { sanitizeUiError } from '../src/lib/ui-error.ts';

const VI_FALLBACK = 'Không thể tải dữ liệu địa điểm.';
const EN_FALLBACK = 'Could not load place details.';

test('never leaks HTTP >= 500 messages regardless of content', () => {
  const cases = [
    new ApiError('Internal error: No fallback available.', 500),
    new ApiError('Unable to find instance for post-service', 503),
    new ApiError('Server down', 503),
    new ApiError('Bad Gateway', 502),
    { status: 504, message: 'Gateway timeout from upstream' },
    { status: 500, message: 'Một thông điệp bất kỳ từ 500' },
  ];
  for (const cause of cases) {
    assert.equal(sanitizeUiError(cause, VI_FALLBACK, 'vi'), VI_FALLBACK);
    assert.equal(sanitizeUiError(cause, EN_FALLBACK, 'en'), EN_FALLBACK);
  }
});

test('strips Resilience4j, Feign, Java, SQL, Python, network, and raw JSON/HTML leaks even without 5xx status', () => {
  const leakyMessages = [
    'Internal error: No fallback available.',
    'Unable to find instance for media-service',
    'CallNotPermittedException: CircuitBreaker post-service is OPEN',
    'org.springframework.web.client.ResourceAccessException: I/O error',
    'java.lang.NullPointerException: Cannot invoke method',
    'feign.RetryableException: connect timed out executing GET http://post-service',
    'ERROR: relation "places" does not exist (SQLSTATE 42P01)',
    'SELECT id FROM posts WHERE place_id = $1 failed',
    'Traceback (most recent call last):\n  File "app/main.py", line 42',
    'sqlalchemy.exc.OperationalError: connection refused',
    'TypeError: Cannot read properties of undefined (reading "id")',
    'Failed to fetch',
    'HTTP 500 Internal Server Error',
    '<html><body>502 Bad Gateway</body></html>',
    '{"timestamp":"2026-12-17","status":500,"error":"Internal Server Error"}',
    'Unauthorized',
    'Server failure',
    'com.socialapp.post.exception.PostNotFoundException: post-123',
    'HTTP 404 Not Found',
    'HTTP 502 Bad Gateway',
    'Error from gateway/proxy upstream',
  ];

  for (const msg of leakyMessages) {
    assert.equal(
      sanitizeUiError(new Error(msg), VI_FALLBACK, 'vi'),
      VI_FALLBACK,
      `expected "${msg}" to be sanitized`,
    );
    assert.equal(
      sanitizeUiError(new ApiError(msg, 400), VI_FALLBACK, 'vi'),
      VI_FALLBACK,
      `expected 400 with technical text "${msg}" to be sanitized`,
    );
  }
});

test('preserves legitimate 4xx Vietnamese and user-facing validation messages', () => {
  const validMessages = [
    new ApiError('Đề xuất này đã được xử lý. Chỉ chọn được đề xuất đang chờ duyệt.', 400),
    new ApiError('Tên địa điểm đã tồn tại trong khu vực này.', 409),
    new ApiError('Bạn không có quyền truy cập mục này.', 403),
    new ApiError('Nhập mã đề xuất cần kiểm tra.', 0),
    new ApiError('Review content must be at most 4000 characters.', 422),
  ];

  for (const cause of validMessages) {
    assert.equal(sanitizeUiError(cause, VI_FALLBACK, 'vi'), cause.message);
  }
});

test('falls back to clean localized default copy when fallback argument is blank', () => {
  assert.equal(
    sanitizeUiError(new ApiError('Internal error: No fallback available.', 500), '', 'vi'),
    'Hệ thống đang gặp sự cố tạm thời. Vui lòng thử lại sau.',
  );
  assert.equal(
    sanitizeUiError(new ApiError('Internal error: No fallback available.', 500), '   ', 'en'),
    'Something went wrong. Please try again shortly.',
  );
  assert.equal(sanitizeUiError(null, VI_FALLBACK, 'vi'), VI_FALLBACK);
  assert.equal(sanitizeUiError(undefined, EN_FALLBACK, 'en'), EN_FALLBACK);
});
