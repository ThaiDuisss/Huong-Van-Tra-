from math import isclose
from typing import Annotated, Literal

from pydantic import Field, SecretStr, model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict
from sqlalchemy.engine import URL

Weight = Annotated[float, Field(ge=0, le=1)]


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        case_sensitive=False,
        extra="ignore",
    )

    app_name: str = "Recommendation-Service"
    app_port: int = 8090

    mysql_host: str = "localhost"
    mysql_port: int = 3306
    mysql_database: str = "recommendation_db"
    mysql_user: str
    mysql_password: SecretStr
    mysql_echo_sql: bool = False

    catalog_service_url: str = "http://localhost:8081"
    level2_inventory_service_url: str | None = None
    level2_stock_timeout_seconds: float = Field(default=3.0, gt=0, le=15)
    level2_history_cache_seconds: float = Field(default=5, ge=0, le=15)
    level2_catalog_cache_seconds: float = Field(default=60, ge=0, le=120)
    level2_stock_cache_seconds: float = Field(default=8.0, ge=0, le=30)
    level2_serving_cache_capacity: int = Field(default=256, ge=1, le=1024)
    bom_candidate_manifest_path: str | None = None
    ingredient_proxy_weight: float = Field(default=1.0, gt=0, allow_inf_nan=False)
    ingredient_direct_weight: float = Field(default=1.5, gt=0, allow_inf_nan=False)
    ingredient_retained_quantity_cap: int = Field(default=5, ge=1)
    ingredient_recency_half_life_days: float = Field(default=60, gt=0, allow_inf_nan=False)
    ingredient_min_pair_boms: int = Field(default=2, ge=1)
    ingredient_initial_weights: tuple[Weight, Weight] = (0.85, 0.15)
    ingredient_selected_weights: tuple[Weight, Weight, Weight] = (0.65, 0.25, 0.10)
    ingredient_combo_min_size: int = Field(default=2, ge=2, le=5)
    ingredient_combo_max_size: int = Field(default=5, ge=2, le=5)
    ingredient_combo_bundle_limit: int = Field(default=10, ge=1, le=10)
    ingredient_combo_candidate_pool_size: int = Field(default=12, ge=1, le=20)
    ingredient_combo_seed_count: int = Field(default=10, ge=1)
    ingredient_combo_min_relevant_boms: int = Field(default=3, ge=1)
    ingredient_combo_size_plausibility: float = Field(default=0.60, gt=0, le=1)
    ingredient_combo_max_recommended_sizes: int = Field(default=3, ge=1, le=3)
    customer_service_url: str | None = None
    customer_taste_read_secret: SecretStr | None = None
    customer_taste_timeout_seconds: float = Field(default=1.0, gt=0, le=5)
    taste_catalog_sync_secret: SecretStr | None = None
    taste_catalog_auto_refresh: bool = False
    taste_catalog_refresh_seconds: int = Field(default=60, ge=5, le=3600)
    taste_catalog_ttl_seconds: int = Field(default=300, ge=10, le=86400)
    taste_catalog_max_variants: int = Field(default=2000, ge=1, le=10000)
    taste_catalog_max_bytes: int = Field(default=4194304, ge=1024, le=16777216)
    taste_catalog_timeout_seconds: float = Field(default=15, gt=0, le=120)
    internal_header_secret: str = Field(default="", repr=False)
    app_environment: Literal["production", "development", "test"] = "production"
    internal_replay_backend: Literal["redis", "memory"] = "redis"
    internal_replay_redis_url: SecretStr | None = None
    internal_context_max_skew_seconds: int = Field(default=60, ge=1, le=300)
    recommendation_internal_callers: str = ""
    recommendation_staff_roles: str = ""  # Explicit operator authorization required.
    catalog_sync_internal_callers: str = "catalog-Service"
    internal_service_name: str = "recommendation-service"
    # client_credentials cho lời gọi service-to-service (File/Catalog-Service). Secret trống => vẫn ký HMAC cũ.
    # Client Keycloak phải tên trùng internal_service_name (danh tính phía nhận là service:<client_id>).
    keycloak_issuer_uri: str = "https://auth.hvtra.id.vn/realms/hvt"
    keycloak_token_uri: str = ""
    service_client_id: str = ""
    service_client_secret: SecretStr | None = Field(default=None, repr=False)
    service_token_timeout_seconds: float = Field(default=10.0, gt=0, le=60)
    file_service_url: str = "http://localhost:8101"
    # Exact origins only; signed storage URLs are never supplied by the caller.
    ai_report_storage_origins: str = "http://localhost:9000"
    ai_report_data_source: Literal["OPERATIONAL", "OFFLINE_EVALUATION"] | None = None
    ai_report_offline_bundle_path: str | None = None
    ai_report_offline_bundle_sha256: str | None = None
    ai_report_file_timeout_seconds: float = 30.0
    ai_report_evaluation_days: int = Field(default=7, ge=1, le=90)
    ai_report_max_period_days: int = Field(default=366, ge=1, le=366)
    ai_report_max_evidence_rows: int = Field(default=20000, ge=1, le=100000)
    # Official authenticated BOM reports: explicit trusted server configuration only.
    # Independent of standalone demo mode/token and never loaded at app startup.
    ai_report_bom_enabled: bool = False
    ai_report_bom_dataset_path: str | None = None
    ai_report_bom_dataset_sha256: str | None = None
    ai_report_bom_dataset_id: str | None = None
    ai_report_bom_model_path: str | None = None
    ai_report_bom_model_sha256: str | None = None

    model_artifact_path: str = "artifacts/lightfm_model.pkl"  # Legacy research training only.
    v1_artifact_path: str = "artifacts/v1_hybrid_model.npz"
    taste_ranking_activation_manifest: str | None = None
    level2_demo_manifest: str | None = None
    level2_demo_manifest_sha256: str | None = None
    level2_demo_scoring_enabled: bool = False
    level2_demo_training_directory: str | None = None
    level2_demo_live_enabled: bool = False
    level2_demo_mysql_server_uuid: str | None = None
    level2_lifecycle_test_directory: str | None = None
    level2_lifecycle_approval_secret: SecretStr | None = None
    recommendation_default_limit: int = 10
    recommendation_max_limit: int = 50

    kafka_bootstrap_servers: str = "localhost:9092"
    kafka_group_id: str = "recommendation-service-order-completed"
    kafka_order_completed_topic: str = "order.completed"
    kafka_return_completed_topic: str = "notification.return.completed"
    kafka_auto_offset_reset: str = "error"
    kafka_enable_auto_commit: bool = False
    kafka_security_protocol: str = "PLAINTEXT"
    kafka_unsupported_security_config_present: bool = Field(default=False, exclude=True, repr=False)
    kafka_consumer_enabled: bool = False
    kafka_consumer_poll_timeout_seconds: float = Field(default=1.0, gt=0, le=30)
    kafka_consumer_shutdown_timeout_seconds: float = Field(default=10.0, gt=0, le=60)
    kafka_consumer_expected_mysql_host: str | None = None
    kafka_consumer_expected_mysql_database: str | None = None
    kafka_consumer_expected_bootstrap_servers: str | None = None
    order_kafka_verification_keys: SecretStr = SecretStr("")

    @model_validator(mode="before")
    @classmethod
    def detect_unsupported_kafka_security_keys(cls, data: object) -> object:
        if not isinstance(data, dict):
            return data
        updated = dict(data)
        updated["kafka_unsupported_security_config_present"] = any(
            isinstance(key, str) and key.upper().startswith(("KAFKA_SASL_", "KAFKA_SSL_"))
            for key in updated
        )
        return updated

    @model_validator(mode="after")
    def validate_ingredient_weights(self):
        if not all(isclose(sum(weights), 1.0) for weights in
                   (self.ingredient_initial_weights, self.ingredient_selected_weights)):
            raise ValueError("Each Ingredient ranking weight set must sum to 1")
        return self

    @model_validator(mode="after")
    def validate_ingredient_combo_sizes(self):
        if self.ingredient_combo_min_size > self.ingredient_combo_max_size:
            raise ValueError("Ingredient combination minimum size must not exceed its maximum size")
        return self

    @property
    def sqlalchemy_database_url(self) -> str:
        return URL.create(
            drivername="mysql+pymysql",
            username=self.mysql_user,
            password=self.mysql_password.get_secret_value(),
            host=self.mysql_host,
            port=self.mysql_port,
            database=self.mysql_database,
            query={"charset": "utf8mb4"},
        ).render_as_string(hide_password=False)

