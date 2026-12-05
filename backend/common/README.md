# yuki-common

跨模块共享的纯 JDK 基础工具与契约常量。API 错误码、响应体、异常处理器与请求 ID 不下沉到 `common`，由 `api` 独立持有。

## 包结构

```text
common
├── logging      LogFields、LogContext
├── pagination   PageRequest、PageResult、SortOrder
├── crypto       CredentialCipher、EncryptedSecret、TokenEstimator、PathNormalizer、DeterministicUuid
├── redis        RedisKeys
├── kafka        KafkaTopics、KafkaConsumerGroups、KafkaPartitionKeys
└── event        EventEnvelope、EventType、EventProducer、SchemaVersion
```

## 依赖红线

`common` 仅依赖 JDK 21 与 `slf4j-api`，严禁依赖 Spring、Redis、Kafka、jOOQ、Jackson。
