"""Unit tests for Keycloak client_credentials service tokens (app.core.service_token / app.core.internal_auth).

Covers the token provider cache and error handling, the shared provider wiring from settings, the choice between a
Bearer service token and the legacy HMAC service identity, and how the File/Catalog clients use those headers.
"""

import unittest
from types import SimpleNamespace
from unittest.mock import patch

import httpx
from fastapi import HTTPException
from pydantic import SecretStr

from app.clients.catalog_client import CatalogClient
from app.clients.file_client import FileClient
from app.core import internal_auth
from app.core.service_token import EXPIRY_SKEW_SECONDS, ServiceTokenError, ServiceTokenProvider, resolve_token_uri

TOKEN_URI = "https://auth.example/realms/hvt/protocol/openid-connect/token"
REQUEST_ID = "7c9e6679-7425-40de-944b-e07fc1f90ae7"


def response(status=200, body=None):
    return httpx.Response(status, json=body if body is not None else {},
                          request=httpx.Request("POST", TOKEN_URI))


class ServiceTokenProviderGetTokenTests(unittest.TestCase):
    """ServiceTokenProvider.get_token()"""

    def setUp(self):
        self.now = 1000.0
        self.calls = []
        self.responses = []

        def post(url, **kwargs):
            self.calls.append((url, kwargs))
            result = self.responses.pop(0)
            if isinstance(result, Exception):
                raise result
            return result

        self.post = post

    def provider(self, secret="secret"):
        return ServiceTokenProvider(TOKEN_URI, "recommendation-service", secret,
                                    http_post=self.post, clock=lambda: self.now)

    def test_get_token_when_cached_should_reuse_until_skew_before_expiry(self):
        """Normal: fetches with client_credentials and reuses the token until 30 s before it expires."""
        self.responses = [response(body={"access_token": "t1", "expires_in": 300}),
                          response(body={"access_token": "t2", "expires_in": 300})]
        provider = self.provider()

        self.assertEqual(provider.get_token(), "t1")
        self.now += 200
        self.assertEqual(provider.get_token(), "t1")
        self.now += 80  # less than 30 s left before the real expiry -> refresh
        self.assertEqual(provider.get_token(), "t2")

        self.assertEqual(len(self.calls), 2)
        url, kwargs = self.calls[0]
        self.assertEqual(url, TOKEN_URI)
        self.assertEqual(kwargs["data"], {"grant_type": "client_credentials",
                                          "client_id": "recommendation-service", "client_secret": "secret"})
        self.assertEqual(kwargs["headers"], {"Accept": "application/json"})
        self.assertEqual(kwargs["timeout"], 10.0)

    def test_get_token_when_exactly_at_cache_deadline_should_refresh(self):
        """Boundary: at now == expires_at (expires_in - 30 s) a new token is requested."""
        self.responses = [response(body={"access_token": "t1", "expires_in": 300}),
                          response(body={"access_token": "t2", "expires_in": 300})]
        provider = self.provider()

        provider.get_token()
        self.now += 300 - EXPIRY_SKEW_SECONDS - 0.001
        self.assertEqual(provider.get_token(), "t1")
        self.now += 0.001
        self.assertEqual(provider.get_token(), "t2")

    def test_get_token_when_expires_in_missing_or_invalid_should_default_to_60_seconds(self):
        """Boundary: missing or non-numeric expires_in falls back to 60 s (cached for 30 s)."""
        for body in ({"access_token": "t1"}, {"access_token": "t1", "expires_in": "soon"}):
            with self.subTest(body=body):
                self.now = 1000.0
                self.responses = [response(body=body), response(body={"access_token": "t2", "expires_in": 300})]
                provider = self.provider()

                self.assertEqual(provider.get_token(), "t1")
                self.now += 29
                self.assertEqual(provider.get_token(), "t1")
                self.now += 1
                self.assertEqual(provider.get_token(), "t2")

    def test_get_token_when_lifetime_shorter_than_skew_should_never_cache(self):
        """Boundary: expires_in <= 30 s is not cached, every call asks Keycloak again."""
        self.responses = [response(body={"access_token": "t1", "expires_in": 20}),
                          response(body={"access_token": "t2", "expires_in": 20})]
        provider = self.provider()

        self.assertEqual(provider.get_token(), "t1")
        self.assertEqual(provider.get_token(), "t2")
        self.assertEqual(len(self.calls), 2)

    def test_get_token_when_endpoint_fails_should_raise_without_leaking_body(self):
        """Abnormal: 401 and a response without access_token raise ServiceTokenError; logs never hold the secret."""
        for bad in (response(401, {"error": "unauthorized_client"}), response(body={"token_type": "Bearer"})):
            with self.subTest(status=bad.status_code):
                self.responses = [bad]
                with self.assertLogs("app.core.service_token", "ERROR") as logs:
                    with self.assertRaises(ServiceTokenError):
                        self.provider().get_token()
                self.assertNotIn("secret", "\n".join(logs.output).replace("client_secret", ""))

    def test_get_token_when_keycloak_unreachable_or_not_json_should_raise(self):
        """Abnormal: connection error and a non-JSON body raise ServiceTokenError("Cannot obtain service access token")."""
        not_json = httpx.Response(200, content=b"<html>", request=httpx.Request("POST", TOKEN_URI))
        for failure in (httpx.ConnectError("refused"), not_json):
            with self.subTest(failure=type(failure).__name__):
                self.responses = [failure]
                with self.assertLogs("app.core.service_token", "ERROR") as logs:
                    with self.assertRaisesRegex(ServiceTokenError, "Cannot obtain service access token"):
                        self.provider().get_token()
                self.assertIn("client=recommendation-service", logs.output[0])

    def test_get_token_when_access_token_empty_or_not_string_should_raise(self):
        """Abnormal: empty or non-string access_token is rejected."""
        for token in ("", 12345, None):
            with self.subTest(token=token):
                self.responses = [response(body={"access_token": token, "expires_in": 300})]
                with self.assertLogs("app.core.service_token", "ERROR"):
                    with self.assertRaisesRegex(ServiceTokenError, "Token endpoint returned no access token"):
                        self.provider().get_token()

    def test_get_token_when_failed_once_should_retry_on_next_call(self):
        """Abnormal -> Normal: a failure is not cached; the next call fetches again."""
        self.responses = [response(503, {}), response(body={"access_token": "t1", "expires_in": 300})]
        provider = self.provider()

        with self.assertLogs("app.core.service_token", "ERROR"):
            with self.assertRaises(ServiceTokenError):
                provider.get_token()
        self.assertEqual(provider.get_token(), "t1")


class ServiceTokenProviderIsConfiguredTests(unittest.TestCase):
    """ServiceTokenProvider.is_configured()"""

    def test_is_configured_when_secret_missing_should_be_false_and_never_call_keycloak(self):
        """Abnormal: empty, blank or None secret -> not configured; get_token raises before any HTTP call."""
        calls = []
        for secret in ("", "   ", None):
            with self.subTest(secret=secret):
                provider = ServiceTokenProvider(TOKEN_URI, "recommendation-service", secret,
                                                http_post=lambda *a, **k: calls.append(a))
                self.assertFalse(provider.is_configured())
                with self.assertRaisesRegex(ServiceTokenError, "Service client credentials are not configured"):
                    provider.get_token()
        self.assertEqual(calls, [])

    def test_is_configured_when_uri_or_client_blank_should_be_false(self):
        """Boundary: blank token URI or blank client id -> not configured."""
        self.assertFalse(ServiceTokenProvider(" ", "recommendation-service", "secret").is_configured())
        self.assertFalse(ServiceTokenProvider(TOKEN_URI, " ", "secret").is_configured())
        self.assertTrue(ServiceTokenProvider(TOKEN_URI, "recommendation-service", "secret").is_configured())


class ResolveTokenUriTests(unittest.TestCase):
    """resolve_token_uri()"""

    def test_resolve_token_uri_should_prefer_explicit_then_derive_from_issuer(self):
        """Normal/Boundary: explicit URI wins (trimmed), else <issuer>/protocol/openid-connect/token, else empty."""
        self.assertEqual(resolve_token_uri("", "https://auth.example/realms/hvt/"), TOKEN_URI)
        self.assertEqual(resolve_token_uri(" https://kc.internal/t ", "https://ignored"), "https://kc.internal/t")
        self.assertEqual(resolve_token_uri("   ", " https://auth.example/realms/hvt "), TOKEN_URI)
        self.assertEqual(resolve_token_uri(None, None), "")


class ServiceTokenProviderFactoryTests(unittest.TestCase):
    """internal_auth.service_token_provider()"""

    def tearDown(self):
        internal_auth._service_token_provider = None

    def settings(self, **overrides):
        values = dict(service_client_secret=SecretStr("s"), keycloak_token_uri="",
                      keycloak_issuer_uri="https://auth.example/realms/hvt", service_client_id="",
                      internal_service_name="Recommendation-Service", service_token_timeout_seconds=5.0)
        values.update(overrides)
        return SimpleNamespace(**values)

    def test_service_token_provider_should_default_to_lowercase_service_name_and_issuer_uri(self):
        """Normal: client id = lowercased internal_service_name; token URI derived from the issuer."""
        internal_auth._service_token_provider = None
        with patch.object(internal_auth, "settings", self.settings()):
            provider = internal_auth.service_token_provider()
        self.assertEqual(provider.client_id, "recommendation-service")
        self.assertEqual(provider.token_uri, TOKEN_URI)
        self.assertTrue(provider.is_configured())

    def test_service_token_provider_should_use_explicit_client_and_uri_and_be_shared(self):
        """Normal: explicit SERVICE_CLIENT_ID / KEYCLOAK_TOKEN_URI are used; the instance is created once."""
        internal_auth._service_token_provider = None
        settings = self.settings(service_client_id=" Reco-Client ", keycloak_token_uri="https://kc.internal/t")
        with patch.object(internal_auth, "settings", settings):
            first = internal_auth.service_token_provider()
            second = internal_auth.service_token_provider()
        self.assertIs(first, second)
        self.assertEqual(first.client_id, "reco-client")
        self.assertEqual(first.token_uri, "https://kc.internal/t")

    def test_service_token_provider_when_secret_not_set_should_not_be_configured(self):
        """Abnormal: SERVICE_CLIENT_SECRET unset -> provider exists but is not configured."""
        internal_auth._service_token_provider = None
        with patch.object(internal_auth, "settings", self.settings(service_client_secret=None)):
            self.assertFalse(internal_auth.service_token_provider().is_configured())


class ServiceAuthHeadersTests(unittest.TestCase):
    """internal_auth.service_auth_headers()"""

    def tearDown(self):
        internal_auth._service_token_provider = None

    def test_service_auth_headers_when_configured_should_send_only_bearer_and_request_id(self):
        """Normal: with a client secret only Authorization: Bearer <token> and X-Request-ID are sent."""
        provider = SimpleNamespace(is_configured=lambda: True, get_token=lambda: "service-access-token")
        with patch.object(internal_auth, "service_token_provider", return_value=provider):
            headers = internal_auth.service_auth_headers(request_id=REQUEST_ID)
        self.assertEqual(headers, {"Authorization": "Bearer service-access-token", "X-Request-ID": REQUEST_ID})

    def test_service_auth_headers_without_request_id_should_generate_uuid(self):
        """Boundary: a random UUID X-Request-ID is generated when none is given."""
        provider = SimpleNamespace(is_configured=lambda: True, get_token=lambda: "service-access-token")
        with patch.object(internal_auth, "service_token_provider", return_value=provider):
            headers = internal_auth.service_auth_headers()
        self.assertRegex(headers["X-Request-ID"], r"^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")

    def test_service_auth_headers_without_secret_should_fall_back_to_signed_service_identity(self):
        """Normal (rollout): without a secret the legacy HMAC service:<name> + SYSTEM identity is signed."""
        provider = SimpleNamespace(is_configured=lambda: False)
        settings = SimpleNamespace(internal_service_name="recommendation-service",
                                   internal_header_secret="explicit-test-secret")
        with patch.object(internal_auth, "service_token_provider", return_value=provider), \
                patch.object(internal_auth, "settings", settings):
            headers = internal_auth.service_auth_headers(request_id=REQUEST_ID)
        self.assertEqual(headers["X-User-ID"], "service:recommendation-service")
        self.assertEqual(headers["X-User_Roles"], "SYSTEM")
        self.assertEqual(headers["X-Request-ID"], REQUEST_ID)
        self.assertEqual(headers["Authorization"], "Bearer service:recommendation-service")
        self.assertRegex(headers["X-Signature"], r"^[0-9a-f]{64}$")

    def test_service_auth_headers_when_fallback_secret_is_default_should_raise_value_error(self):
        """Abnormal: the HMAC fallback refuses the well-known dev secret."""
        provider = SimpleNamespace(is_configured=lambda: False)
        settings = SimpleNamespace(internal_service_name="recommendation-service",
                                   internal_header_secret="dev-internal-header-secret")
        with patch.object(internal_auth, "service_token_provider", return_value=provider), \
                patch.object(internal_auth, "settings", settings):
            with self.assertRaisesRegex(ValueError, "Explicit internal authentication secret is required"):
                internal_auth.service_auth_headers()

    def test_service_auth_headers_when_token_fails_should_not_fall_back_to_hmac(self):
        """Abnormal: a token failure raises ServiceTokenError instead of silently signing HMAC headers."""
        def fail():
            raise ServiceTokenError("down")
        provider = SimpleNamespace(is_configured=lambda: True, get_token=fail)
        with patch.object(internal_auth, "service_token_provider", return_value=provider):
            with self.assertRaises(ServiceTokenError):
                internal_auth.service_auth_headers()


class FileClientServiceTokenTests(unittest.TestCase):
    """FileClient._request() with service tokens"""

    def settings(self):
        return SimpleNamespace(ai_report_file_timeout_seconds=1.0, file_service_url="http://file.test/")

    def test_request_when_token_unavailable_should_map_to_503(self):
        """Abnormal: ServiceTokenError -> HTTPException 503 "Service authentication unavailable"."""
        with patch("app.clients.file_client.get_settings", return_value=self.settings()), \
                patch("app.clients.file_client.service_auth_headers", side_effect=ServiceTokenError("down")):
            with self.assertRaises(HTTPException) as raised:
                FileClient().orphan_candidates()
        self.assertEqual(raised.exception.status_code, 503)
        self.assertEqual(raised.exception.detail, "Service authentication unavailable")

    def test_request_should_send_service_token_headers_to_file_service(self):
        """Normal: the Bearer service token headers are sent to the File-Service internal API."""
        headers = {"Authorization": "Bearer service-access-token", "X-Request-ID": REQUEST_ID}
        with patch("app.clients.file_client.get_settings", return_value=self.settings()), \
                patch("app.clients.file_client.service_auth_headers", return_value=dict(headers)), \
                patch("app.clients.file_client.httpx.Client") as mocked:
            request = mocked.return_value.__enter__.return_value.request
            request.return_value = httpx.Response(200, json=[])
            FileClient().orphan_candidates()
        method, url = request.call_args.args[:2]
        self.assertEqual((method, url), ("GET", "http://file.test/internal/file/ai-reports/orphans"))
        self.assertEqual(request.call_args.kwargs["headers"], headers)


class CatalogClientServiceTokenTests(unittest.TestCase):
    """CatalogClient.get_page() with service tokens"""

    def test_get_page_should_send_service_auth_headers(self):
        """Normal: catalog sync calls use service_auth_headers() (Bearer token when configured)."""
        seen = {}

        def handler(request):
            seen.update(request.headers)
            return httpx.Response(200, json={"content": []})

        client = CatalogClient(base_url="http://catalog.test")
        client.client = httpx.Client(base_url="http://catalog.test", transport=httpx.MockTransport(handler))
        with patch("app.clients.catalog_client.service_auth_headers",
                   return_value={"Authorization": "Bearer service-access-token", "X-Request-ID": REQUEST_ID}):
            self.assertEqual(client.get_page("/api/catalog/products"), {"content": []})
        client.close()
        self.assertEqual(seen["authorization"], "Bearer service-access-token")
        self.assertEqual(seen["x-request-id"], REQUEST_ID)
        self.assertNotIn("x-signature", seen)


if __name__ == "__main__":
    unittest.main()
