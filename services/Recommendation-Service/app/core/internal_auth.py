import hashlib
import hmac
import threading
import uuid
import time

from app.core.config import settings
from app.core.service_token import ServiceTokenProvider, resolve_token_uri

_provider_lock = threading.Lock()
_service_token_provider: ServiceTokenProvider | None = None


def service_token_provider() -> ServiceTokenProvider:
    """Provider dùng chung (cache token trong process). Client id mặc định là internal_service_name."""
    global _service_token_provider
    with _provider_lock:
        if _service_token_provider is None:
            secret = settings.service_client_secret.get_secret_value() if settings.service_client_secret else ""
            _service_token_provider = ServiceTokenProvider(
                resolve_token_uri(settings.keycloak_token_uri, settings.keycloak_issuer_uri),
                (settings.service_client_id or settings.internal_service_name).strip().lower(),
                secret,
                timeout_seconds=settings.service_token_timeout_seconds,
            )
        return _service_token_provider


def service_auth_headers(request_id: str | None = None) -> dict[str, str]:
    """Header xác thực cho lời gọi nền tới service Java.

    Có client secret: chỉ gửi ``Authorization: Bearer <token>`` + ``X-Request-ID`` (không gửi header HMAC nào).
    Chưa có: giữ HMAC ``service:<internal_service_name>`` + SYSTEM như trước. Lỗi lấy token ném
    ``ServiceTokenError``, không lặng lẽ quay về HMAC.
    """
    provider = service_token_provider()
    if provider.is_configured():
        return {
            "Authorization": f"Bearer {provider.get_token()}",
            "X-Request-ID": request_id or str(uuid.uuid4()),
        }
    return generate_internal_auth_headers(
        user_id=f"service:{settings.internal_service_name}", roles="SYSTEM", request_id=request_id)


def generate_internal_auth_headers(
    user_id: str | None = None,
    roles: str | None = None,
    request_id: str | None = None,
    authorization: str | None = None,
    *, method: str | None = None, path: str | None = None, query: str = "",
    timestamp: int | None = None, nonce: str | None = None,
    customer_id: str = "", token_expires_at: int = 0,
) -> dict[str, str]:
    service_name = settings.internal_service_name
    if not settings.internal_header_secret or settings.internal_header_secret == "dev-internal-header-secret":
        raise ValueError("Explicit internal authentication secret is required")
    uid = user_id or f"service:{service_name}"
    r = roles or "SYSTEM"
    req_id = request_id or str(uuid.uuid4())
    auth = authorization or f"Bearer service:{service_name}"

    raw = "\n".join([
        uid,
        r,
        req_id,
        auth,
    ])

    signature = hmac.new(
        settings.internal_header_secret.encode("utf-8"),
        raw.encode("utf-8"),
        hashlib.sha256,
    ).hexdigest()

    headers = {
        "X-User-ID": uid,
        "X-User_Roles": r,
        "X-Request-ID": req_id,
        "Authorization": auth,
        "X-Signature": signature,
    }
    if method is not None or path is not None:
        if not method or not path:
            raise ValueError("Both method and downstream path are required")
        from app.core.recommendation_auth import context_text
        extension = (str(int(time.time()) if timestamp is None else timestamp),
                     nonce or str(uuid.uuid4()), customer_id, str(token_expires_at))
        headers.update(zip(("X-Internal-Timestamp", "X-Internal-Nonce", "X-Customer-ID", "X-Token-Expires-At"), extension))
        headers['X-Context-Signature'] = hmac.new(settings.internal_header_secret.encode(),
            context_text((uid, r, req_id, auth), extension, method, path, query).encode(), hashlib.sha256).hexdigest()
    return headers
