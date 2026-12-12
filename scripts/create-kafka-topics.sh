#!/usr/bin/env bash
# Creates the shared Kafka topics of the deployment plan (section 4.3) and their .dlq, on the
# control-plane broker. The broker does not create topics by itself (auto-create is off).
#
# Usage, on the Kafka LXC (172.16.1.244) once the broker runs (scripts/control-plane.sh kafka):
#   scripts/create-kafka-topics.sh
# Safe to run again: existing topics are kept. Single broker: replication factor 1.
# Not listed here: G1's own topics (fse.validee, paiement.ordonne, ...) and the G5 final-bundle topic's
# settings are created by those services at startup; a topic that already exists is left as it is.
set -euo pipefail

CONTAINER="${KAFKA_CONTAINER:-kafka}"
PARTITIONS="${KAFKA_PARTITIONS:-3}"
TOPICS=(
  g4.dossier.research-consented       # A: ms-mdp-clinique -> ms-entrepot-omop
  g5.discharge.finalized              # B: G5 (scribe, discharge, exchange) -> ms-mdp-clinique, ms-facturation-amo
  g2.dispensation.private.completed   # C: ms-pharmacy-sentinel (private pharmacies) -> ms-mdp-clinique
  g4.dispensation.public.completed    # C: ms-pharmacy-sentinel (public pharmacies)  -> ms-mdp-clinique
)

kafka_topics() { docker exec "$CONTAINER" /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 "$@"; }

[ "$(docker inspect -f '{{.State.Running}}' "$CONTAINER" 2>/dev/null)" = "true" ] \
  || { echo "Container '$CONTAINER' is not running: start the broker first (scripts/control-plane.sh kafka)." >&2; exit 1; }
for i in $(seq 1 30); do
  kafka_topics --list >/dev/null 2>&1 && break
  [ "$i" = 30 ] && { echo "Broker not ready after 60 s: check 'docker logs $CONTAINER'." >&2; exit 1; }
  sleep 2
done

for topic in "${TOPICS[@]}"; do
  for name in "$topic" "$topic.dlq"; do
    kafka_topics --create --if-not-exists --topic "$name" --partitions "$PARTITIONS" --replication-factor 1 >/dev/null
    echo "  $name"
  done
done
echo "Topics on the broker:"
kafka_topics --list
