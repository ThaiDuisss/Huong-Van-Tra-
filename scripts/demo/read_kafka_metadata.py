"""Broker metadata only: no consumer instance, joins, commits, resets or publish."""
import json
from datetime import datetime, timezone
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[2]
SERVICE = ROOT / "services/Recommendation-Service"
sys.path.insert(0, str(SERVICE))
from app.core.settings import Settings
from confluent_kafka import ConsumerGroupTopicPartitions, TopicPartition
from confluent_kafka.admin import AdminClient, OffsetSpec


def main():
    cfg = Settings(_env_file=SERVICE / "recommend.env")
    topics = [cfg.kafka_order_completed_topic, cfg.kafka_return_completed_topic]
    result = {"captured_at_utc": datetime.now(timezone.utc).isoformat(),
              "configuration_source": "recommend.env; not running process environment proof",
              "group_id": cfg.kafka_group_id, "topics": topics,
              "consumer_created": False, "offsets_changed": False, "events_published": 0,
              "status": "UNAVAILABLE"}
    try:
        admin = AdminClient({"bootstrap.servers": cfg.kafka_bootstrap_servers,
                             "socket.timeout.ms": 5000, "log_level": 0})
        metadata = admin.list_topics(timeout=5)
        result["topic_partitions"] = {t: sorted(metadata.topics[t].partitions) for t in topics if t in metadata.topics}
        group = admin.describe_consumer_groups([cfg.kafka_group_id], request_timeout=5)[cfg.kafka_group_id].result()
        result["group_state"] = str(group.state)
        result["member_count"] = len(group.members)
        committed = admin.list_consumer_group_offsets([ConsumerGroupTopicPartitions(cfg.kafka_group_id)], request_timeout=5)[cfg.kafka_group_id].result()
        rows = []
        for tp in committed.topic_partitions:
            if tp.topic not in topics:
                continue
            response = admin.list_offsets({TopicPartition(tp.topic, tp.partition): OffsetSpec.latest()}, request_timeout=5)
            end = next(iter(response.values())).result().offset
            rows.append({"topic": tp.topic, "partition": tp.partition, "committed": tp.offset,
                         "end_offset": end, "lag": end - tp.offset if tp.offset >= 0 else None})
        result["offsets"] = rows
        result["status"] = "METADATA_READ_ONLY_VERIFIED"
    except Exception as failure:
        result["error_type"] = type(failure).__name__
    path = Path("E:/HVTRA-Documentation/Shared-Database-Demo-V1/evidence/kafka_metadata.json")
    path.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(result))


if __name__ == "__main__":
    main()
