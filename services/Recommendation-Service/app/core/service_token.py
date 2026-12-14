"""Keycloak ``client_credentials`` token cho lời gọi service-to-service (thay chữ ký HMAC tự ký).

Khi ``SERVICE_CLIENT_SECRET`` được cấu hình, service gửi ``Authorization: Bearer <access_token>``; phía Java
(Common-Service) verify token qua JWKS và nhận danh tính ``service:<azp>`` + SYSTEM nếu client nằm trong danh sách
tin cậy. Chưa cấu hình thì vẫn dùng HMAC cũ để rollout từng bước.

Token và secret không bao giờ được ghi log; log chỉ có client id, token URI và tên lớp lỗi.
"""

from __future__ import annotations

import logging
import threading
import time
from collections.abc import Callable

import httpx

logger = logging.getLogger(__name__)

EXPIRY_SKEW_SECONDS = 30


class ServiceTokenError(RuntimeError):
    """Không lấy được token service account (Keycloak lỗi, sai secret, response thiếu token)."""


class ServiceTokenProvider:
    def __init__(
        self,
        token_uri: str,
        client_id: str,
        client_secret: str | None,
        *,
        timeout_seconds: float = 10.0,
        http_post: Callable[..., httpx.Response] | None = None,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        self._token_uri = token_uri
        self._client_id = client_id
        self._client_secret = client_secret or ""
        self._timeout = timeout_seconds
        self._http_post = http_post or httpx.post
        self._clock = clock
        self._lock = threading.Lock()
        self._token: str | None = None
        self._expires_at = 0.0

    @property
    def client_id(self) -> str:
        return self._client_id

    @property
    def token_uri(self) -> str:
        return self._token_uri

    def is_configured(self) -> bool:
        return bool(self._token_uri.strip() and self._client_id.strip() and self._client_secret.strip())

    def get_token(self) -> str:
        if not self.is_configured():
            raise ServiceTokenError("Service client credentials are not configured")
        with self._lock:
            now = self._clock()
            if self._token and now < self._expires_at:
                return self._token
            token, expires_in = self._fetch()
            self._token = token
            self._expires_at = now + max(0, expires_in - EXPIRY_SKEW_SECONDS)
            return token

    def _fetch(self) -> tuple[str, int]:
        try:
            response = self._http_post(
                self._token_uri,
                data={
                    "grant_type": "client_credentials",
                    "client_id": self._client_id,
                    "client_secret": self._client_secret,
                },
                headers={"Accept": "application/json"},
                timeout=self._timeout,
            )
            response.raise_for_status()
            body = response.json()
        except (httpx.HTTPError, ValueError) as error:
            # Không đưa body lỗi vào log: có thể chứa thông tin client.
            logger.error("Service token request failed: client=%s uri=%s error=%s",
                         self._client_id, self._token_uri, type(error).__name__)
            raise ServiceTokenError("Cannot obtain service access token") from None

        token = body.get("access_token") if isinstance(body, dict) else None
        if not isinstance(token, str) or not token:
            logger.error("Service token response without access_token: client=%s", self._client_id)
            raise ServiceTokenError("Token endpoint returned no access token")
        expires_in = body.get("expires_in", 60)
        try:
            expires_in = int(expires_in)
        except (TypeError, ValueError):
            expires_in = 60
        return token, expires_in


def resolve_token_uri(explicit_uri: str | None, issuer_uri: str | None) -> str:
    """URI token: cấu hình tường minh, hoặc ``<issuer>/protocol/openid-connect/token``."""
    if explicit_uri and explicit_uri.strip():
        return explicit_uri.strip()
    if issuer_uri and issuer_uri.strip():
        return issuer_uri.strip().rstrip("/") + "/protocol/openid-connect/token"
    return ""
