# LogPod — AI-Powered Observability Platform

> Collect logs from any service → stream through Kafka → store in Elasticsearch → AI analysis with Claude → reports in MongoDB → K8s pod discovery

---

## Architecture

```
Your Service (any language)
        │  POST /api/v1/logs
        ▼
logpod-ingestion-service  :8085   ← Spring Boot
        │  Kafka  (logs-topic)
        ▼
logpod-processor-service  :8086   ← Spring Boot
    ├── Kafka Consumer  →  Elasticsearch (logpod-logs index)
    ├── SSE live stream  →  Dashboard
    ├── Search API       →  Dashboard
    ├── AI Chat (Claude) →  Dashboard
    ├── Report Generator →  MongoDB (logpod_reports)
    ├── Report Scheduler →  auto-reports every N minutes
    ├── Anomaly Engine   →  error spikes + dependency correlation
    └── K8s Discovery    →  pods, namespaces, services
        │
        ▼
logpod-dashboard  :5173   ← React + Vite
```

---

## Quick Start

### 1. Start Infrastructure

```bash
cd infra
docker compose up -d
```

Starts: Kafka, Elasticsearch, MongoDB, Kibana, Grafana.

Wait ~20 seconds for services to initialize.

### 2. Set Anthropic API Key

In `logpod-processor-service/src/main/resources/application.yml`, set:

```yaml
logpod:
  ai:
    anthropic-api-key: sk-ant-xxxxxxxx
```

Or set the environment variable:
```bash
export ANTHROPIC_API_KEY=sk-ant-xxxxxxxx
```

### 3. Start Ingestion Service

```bash
cd logpod-ingestion-service
./mvnw spring-boot:run
```

Runs on **http://localhost:8085**

### 4. Start Processor Service

```bash
cd logpod-processor-service
./mvnw spring-boot:run
```

Runs on **http://localhost:8086**

### 5. Start Dashboard

```bash
cd logpod-dashboard
npm install
npm run dev
```

Opens at **http://localhost:5173**

---

## Kubernetes Integration

### Option A — Kubeconfig (Development / Local)

Point `logpod.kubernetes.kubeconfig` to your `~/.kube/config`.
Set `logpod.kubernetes.in-cluster: false` (default).

### Option B — In-Cluster (Production)

Deploy logpod-processor-service as a pod with a `ServiceAccount` that has read access to pods/services/namespaces.

```yaml
# application.yml inside cluster
logpod:
  kubernetes:
    in-cluster: true
```

Example RBAC:

```yaml
apiVersion: rbac.authorization.k8s.io/v1
kind: ClusterRole
metadata:
  name: logpod-reader
rules:
  - apiGroups: [""]
    resources: ["pods", "services", "namespaces"]
    verbs: ["get", "list", "watch"]
---
apiVersion: rbac.authorization.k8s.io/v1
kind: ClusterRoleBinding
metadata:
  name: logpod-reader-binding
subjects:
  - kind: ServiceAccount
    name: default
    namespace: logpod
roleRef:
  kind: ClusterRole
  name: logpod-reader
  apiGroup: rbac.authorization.k8s.io
```

### Connect Your Pod's Logs — Fluent Bit DaemonSet

Deploy this in your cluster to auto-ship all pod logs to LogPod:

```yaml
# fluent-bit-daemonset.yaml
apiVersion: apps/v1
kind: DaemonSet
metadata:
  name: fluent-bit
  namespace: kube-system
spec:
  selector:
    matchLabels:
      app: fluent-bit
  template:
    metadata:
      labels:
        app: fluent-bit
    spec:
      tolerations:
        - key: node-role.kubernetes.io/master
          effect: NoSchedule
      containers:
        - name: fluent-bit
          image: fluent/fluent-bit:2.2
          volumeMounts:
            - name: varlog
              mountPath: /var/log
            - name: config
              mountPath: /fluent-bit/etc/
          env:
            - name: LOGPOD_HOST
              value: "logpod-ingestion-service.logpod.svc.cluster.local"
            - name: LOGPOD_PORT
              value: "8085"
      volumes:
        - name: varlog
          hostPath:
            path: /var/log
        - name: config
          configMap:
            name: fluent-bit-config
---
apiVersion: v1
kind: ConfigMap
metadata:
  name: fluent-bit-config
  namespace: kube-system
data:
  fluent-bit.conf: |
    [SERVICE]
        Flush 1
        Log_Level info
        
    [INPUT]
        Name              tail
        Path              /var/log/containers/*.log
        Parser            docker
        Tag               kube.*
        Refresh_Interval  5
        Mem_Buf_Limit     5MB

    [FILTER]
        Name                kubernetes
        Match               kube.*
        Kube_URL            https://kubernetes.default.svc:443
        Merge_Log           On
        Keep_Log            Off
        K8S-Logging.Parser  On
        K8S-Logging.Exclude On

    [OUTPUT]
        Name        http
        Match       *
        Host        ${LOGPOD_HOST}
        Port        ${LOGPOD_PORT}
        URI         /api/v1/logs
        Format      json
        Header      Content-Type application/json
```

---

## Sending Logs — All Languages

### cURL / Any HTTP client
```bash
curl -X POST http://localhost:8085/api/v1/logs \
  -H "Content-Type: application/json" \
  -d '{"service":"payment-service","level":"ERROR","message":"DB timeout","traceId":"abc-123"}'
```

### Python
```python
import requests, datetime

requests.post("http://localhost:8085/api/v1/logs", json={
    "service": "ml-service",
    "level": "ERROR",
    "message": "Model inference failed",
    "timestamp": datetime.datetime.utcnow().isoformat() + "Z",
    "environment": "production"
})
```

### Node.js
```js
await fetch("http://localhost:8085/api/v1/logs", {
  method: "POST",
  headers: { "Content-Type": "application/json" },
  body: JSON.stringify({
    service: "node-api",
    level: "WARN",
    message: "Slow DB query",
    timestamp: new Date().toISOString()
  })
});
```

### Spring Boot
```java
restTemplate.postForEntity("http://localhost:8085/api/v1/logs",
  Map.of("service","order-svc","level","ERROR","message","Payment failed"),
  Void.class);
```

---

## API Reference

| Endpoint | Method | Description |
|---|---|---|
| `/api/v1/logs` | POST | Ingest single log |
| `/api/v1/logs/batch` | POST | Ingest batch |
| `/api/v1/logs` | GET | Search logs (filters: service, level, q, from, to) |
| `/api/v1/stream/logs` | SSE | Live log stream |
| `/api/v1/ai/chat` | POST | AI Q&A: `{"question":"...", "service":"..."}` |
| `/api/v1/reports/generate` | POST | Generate report now: `?intervalMinutes=5` |
| `/api/v1/reports/schedule` | POST | Schedule auto-report: `?intervalMinutes=5` |
| `/api/v1/reports/schedule` | DELETE | Stop schedule |
| `/api/v1/reports/schedules` | GET | Active schedule intervals |
| `/api/v1/reports` | GET | Recent reports |
| `/api/v1/anomalies` | GET | Detected anomalies |
| `/api/v1/cluster/snapshot` | GET | K8s cluster state |
| `/api/v1/cluster/ask` | POST | AI Q&A about cluster |
| `/api/v1/cluster/refresh` | GET | Force K8s refresh |
| `/api/v1/logs/stats` | GET | Error counts by service |
| `/api/v1/logs/services` | GET | All indexed service names |

---

## Features

| Feature | Status |
|---|---|
| Universal log ingestion (any format, any language) | ✅ |
| Kafka streaming pipeline | ✅ |
| Elasticsearch storage + full-text search | ✅ |
| SSE live log stream to dashboard | ✅ |
| AI log analysis chat (Claude Sonnet 4) | ✅ |
| AI-generated reports (Markdown) | ✅ |
| Scheduled auto-reports (every 1/2/3/5/10/30/60 min) | ✅ |
| Reports stored in MongoDB with metadata | ✅ |
| Anomaly detection (error spikes, dependency correlation) | ✅ |
| AI root-cause analysis on anomalies | ✅ |
| Kubernetes pod/service/namespace discovery | ✅ |
| AI Q&A about cluster health | ✅ |
| React dashboard with 8 panels | ✅ |
| Filter/search logs by any field | ✅ |
| Log detail inspector | ✅ |
| Integration guide with code examples | ✅ |
