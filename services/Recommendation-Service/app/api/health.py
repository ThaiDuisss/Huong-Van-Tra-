from fastapi import APIRouter, Depends, Request, Response, status
from sqlalchemy import text
from sqlalchemy.exc import SQLAlchemyError
from sqlalchemy.orm import Session

from app.core.config import get_settings
from app.database.session import get_db

router = APIRouter(tags=["health"])


def _consumer_health(request: Request, settings) -> dict[str, object]:
    consumer = getattr(request.app.state, "kafka_consumer", None)
    if consumer is None:
        return {
            "kafka_consumer": "DISABLED" if not settings.kafka_consumer_enabled else "STARTING",
            "kafka_consumer_error": None,
            "kafka_assigned_partitions": 0,
            "kafka_paused_partitions": 0,
        }
    snapshot = consumer.snapshot()
    return {
        "kafka_consumer": snapshot.state,
        "kafka_consumer_error": snapshot.error_code,
        "kafka_assigned_partitions": snapshot.assigned_partitions,
        "kafka_paused_partitions": snapshot.paused_partitions,
    }


@router.get("/health")
def health(request: Request, response: Response, db: Session = Depends(get_db)) -> dict[str, object]:
    settings = get_settings()
    consumer_info = _consumer_health(request, settings)
    try:
        db.execute(text("SELECT 1"))
    except SQLAlchemyError:
        response.status_code = status.HTTP_503_SERVICE_UNAVAILABLE
        return {
            "service": settings.app_name,
            "status": "DOWN",
            "database": "DOWN",
            **consumer_info,
        }

    consumer_state = consumer_info["kafka_consumer"]
    if consumer_state in ("DISABLED", "RUNNING", "STANDBY"):
        return {
            "service": settings.app_name,
            "status": "UP",
            "database": "UP",
            **consumer_info,
        }

    response.status_code = status.HTTP_503_SERVICE_UNAVAILABLE
    return {
        "service": settings.app_name,
        "status": "DOWN" if consumer_state == "FAILED" else "DEGRADED",
        "database": "UP",
        **consumer_info,
    }

