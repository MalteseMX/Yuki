#!/bin/sh
# Install the InfiniLabs analysis-ik plugin into the shared Elasticsearch
# plugin/config volumes before the Elasticsearch container starts.
set -eu

ES_VERSION="${ES_VERSION:-}"
if [ -z "$ES_VERSION" ]; then
  es_jar="$(ls /usr/share/elasticsearch/lib/elasticsearch-[0-9]*.jar 2>/dev/null | head -n1 || true)"
  [ -n "$es_jar" ] || {
    echo "cannot determine Elasticsearch version from /usr/share/elasticsearch/lib" >&2
    exit 1
  }
  ES_VERSION="$(basename "$es_jar" .jar)"
  ES_VERSION="${ES_VERSION#elasticsearch-}"
fi

IK_PLUGIN_URL="${IK_PLUGIN_URL:-https://release.infinilabs.com/analysis-ik/stable/elasticsearch-analysis-ik-${ES_VERSION}.zip}"
PLUGIN_DIR=/usr/share/elasticsearch/plugins/analysis-ik
CONFIG_DIR=/usr/share/elasticsearch/config/analysis-ik

mkdir -p "$CONFIG_DIR"

if [ -f "$PLUGIN_DIR/elasticsearch-analysis-ik-${ES_VERSION}.jar" ] \
  && [ -f "$CONFIG_DIR/IKAnalyzer.cfg.xml" ]; then
  echo "analysis-ik ${ES_VERSION} already installed"
else
  if [ -d "$PLUGIN_DIR" ]; then
    /usr/share/elasticsearch/bin/elasticsearch-plugin remove --purge analysis-ik \
      || rm -rf "$PLUGIN_DIR"
  fi
  /usr/share/elasticsearch/bin/elasticsearch-plugin install --batch "$IK_PLUGIN_URL"
fi

chown -R 1000:0 /usr/share/elasticsearch/plugins "$CONFIG_DIR"
