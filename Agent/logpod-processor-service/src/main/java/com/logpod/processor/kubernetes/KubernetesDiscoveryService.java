package com.logpod.processor.kubernetes;

import io.kubernetes.client.openapi.ApiClient;
import io.kubernetes.client.openapi.ApiException;
import io.kubernetes.client.openapi.Configuration;
import io.kubernetes.client.openapi.apis.CoreV1Api;
import io.kubernetes.client.openapi.models.*;
import io.kubernetes.client.util.Config;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/**
 * Kubernetes Resource Discovery Engine.
 *
 * Automatically polls the K8s API to discover:
 * - Pods (with container states, restart counts, readiness)
 * - Namespaces
 * - Services (with ports)
 *
 * Works in two modes:
 *  1. in-cluster=true  → uses ServiceAccount token (when deployed in K8s)
 *  2. in-cluster=false → uses local ~/.kube/config (for development)
 *
 * The latest snapshot is cached and returned instantly to the REST API.
 */
@Slf4j
@Service
public class KubernetesDiscoveryService {

    @Value("${logpod.kubernetes.in-cluster:false}")
    private boolean inCluster;

    @Value("${logpod.kubernetes.kubeconfig:#{systemProperties['user.home']}/.kube/config}")
    private String kubeconfigPath;

    private final AtomicReference<ClusterSnapshot> snapshotRef = new AtomicReference<>(emptySnapshot());
    private CoreV1Api coreV1Api;
    private boolean k8sAvailable = false;

    @PostConstruct
    public void init() {
        try {
            ApiClient client;
            if (inCluster) {
                client = Config.fromCluster();
                log.info("[K8s] Using in-cluster configuration");
            } else {
                client = Config.fromConfig(kubeconfigPath);
                log.info("[K8s] Using kubeconfig: {}", kubeconfigPath);
            }
            client.setReadTimeout(10_000);
            client.setConnectTimeout(5_000);
            Configuration.setDefaultApiClient(client);
            coreV1Api = new CoreV1Api(client);
            k8sAvailable = true;
            log.info("[K8s] Kubernetes client initialized successfully");
            // Run initial discovery
            refreshSnapshot();
        } catch (Exception e) {
            log.warn("[K8s] Kubernetes not available — running without cluster discovery: {}", e.getMessage());
            k8sAvailable = false;
        }
    }

    /** Refresh every 30 seconds */
    @Scheduled(fixedDelay = 30_000)
    public void scheduledRefresh() {
        if (k8sAvailable) {
            refreshSnapshot();
        }
    }

    /** Get the latest cached snapshot */
    public ClusterSnapshot getSnapshot() {
        return snapshotRef.get();
    }

    /** Force a refresh and return the new snapshot */
    public ClusterSnapshot refresh() {
        if (!k8sAvailable) {
            return emptySnapshot();
        }
        refreshSnapshot();
        return snapshotRef.get();
    }

    public boolean isK8sAvailable() {
        return k8sAvailable;
    }

    // ─────────────────────────────────────────────────────────────────────────

    private void refreshSnapshot() {
        try {
            List<ClusterSnapshot.PodInfo> pods = discoverPods();
            List<String> namespaces = discoverNamespaces();
            List<ClusterSnapshot.ServiceInfo> services = discoverServices();

            long running = pods.stream().filter(p -> "Running".equals(p.getStatus())).count();
            long failed  = pods.stream().filter(p -> "Failed".equals(p.getStatus())).count();
            long pending = pods.stream().filter(p -> "Pending".equals(p.getStatus())).count();

            ClusterSnapshot snapshot = ClusterSnapshot.builder()
                    .pods(pods)
                    .namespaces(namespaces)
                    .services(services)
                    .totalPods(pods.size())
                    .runningPods((int) running)
                    .failedPods((int) failed)
                    .pendingPods((int) pending)
                    .capturedAt(Instant.now().toEpochMilli())
                    .build();

            snapshotRef.set(snapshot);
            log.debug("[K8s] Snapshot refreshed: {} pods, {} namespaces, {} services",
                    pods.size(), namespaces.size(), services.size());

        } catch (ApiException e) {
            log.error("[K8s] API error during discovery: {} — {}", e.getCode(), e.getResponseBody());
        } catch (Exception e) {
            log.error("[K8s] Discovery error: {}", e.getMessage());
        }
    }

    private List<ClusterSnapshot.PodInfo> discoverPods() throws ApiException {
        V1PodList podList = coreV1Api.listPodForAllNamespaces(
                null, null, null, null, null, null, null, null, null, null);

        return podList.getItems().stream().map(pod -> {
            V1PodStatus status = pod.getStatus();
            V1ObjectMeta meta = pod.getMetadata();

            List<ClusterSnapshot.ContainerInfo> containers = new ArrayList<>();
            if (status != null && status.getContainerStatuses() != null) {
                for (V1ContainerStatus cs : status.getContainerStatuses()) {
                    String state = "unknown";
                    if (cs.getState() != null) {
                        if (cs.getState().getRunning() != null) state = "running";
                        else if (cs.getState().getWaiting() != null) state = "waiting";
                        else if (cs.getState().getTerminated() != null) state = "terminated";
                    }
                    containers.add(ClusterSnapshot.ContainerInfo.builder()
                            .name(cs.getName())
                            .image(cs.getImage())
                            .ready(Boolean.TRUE.equals(cs.getReady()))
                            .restartCount(cs.getRestartCount() != null ? cs.getRestartCount() : 0)
                            .state(state)
                            .build());
                }
            }

            boolean ready = containers.stream().allMatch(ClusterSnapshot.ContainerInfo::isReady);
            String podStatus = status != null && status.getPhase() != null ? status.getPhase() : "Unknown";

            return ClusterSnapshot.PodInfo.builder()
                    .name(meta != null ? meta.getName() : "unknown")
                    .namespace(meta != null ? meta.getNamespace() : "default")
                    .status(podStatus)
                    .phase(podStatus)
                    .nodeName(status != null ? status.getHostIP() : null)
                    .podIp(status != null ? status.getPodIP() : null)
                    .containers(containers)
                    .labels(meta != null && meta.getLabels() != null ? meta.getLabels() : Map.of())
                    .createdAt(meta != null && meta.getCreationTimestamp() != null
                            ? meta.getCreationTimestamp().toString() : null)
                    .ready(ready)
                    .build();
        }).collect(Collectors.toList());
    }

    private List<String> discoverNamespaces() throws ApiException {
        V1NamespaceList nsList = coreV1Api.listNamespace(
                null, null, null, null, null, null, null, null, null, null);
        return nsList.getItems().stream()
                .map(ns -> ns.getMetadata() != null ? ns.getMetadata().getName() : "unknown")
                .collect(Collectors.toList());
    }

    private List<ClusterSnapshot.ServiceInfo> discoverServices() throws ApiException {
        V1ServiceList svcList = coreV1Api.listServiceForAllNamespaces(
                null, null, null, null, null, null, null, null, null, null);
        return svcList.getItems().stream().map(svc -> {
            V1ObjectMeta meta = svc.getMetadata();
            V1ServiceSpec spec = svc.getSpec();
            List<String> ports = new ArrayList<>();
            if (spec != null && spec.getPorts() != null) {
                for (V1ServicePort p : spec.getPorts()) {
                    ports.add((p.getName() != null ? p.getName() + ":" : "") + p.getPort());
                }
            }
            return ClusterSnapshot.ServiceInfo.builder()
                    .name(meta != null ? meta.getName() : "unknown")
                    .namespace(meta != null ? meta.getNamespace() : "default")
                    .type(spec != null ? spec.getType() : "ClusterIP")
                    .ports(ports)
                    .clusterIp(spec != null ? spec.getClusterIP() : null)
                    .build();
        }).collect(Collectors.toList());
    }

    private static ClusterSnapshot emptySnapshot() {
        return ClusterSnapshot.builder()
                .pods(List.of())
                .namespaces(List.of())
                .services(List.of())
                .totalPods(0)
                .runningPods(0)
                .failedPods(0)
                .pendingPods(0)
                .capturedAt(Instant.now().toEpochMilli())
                .build();
    }
}
