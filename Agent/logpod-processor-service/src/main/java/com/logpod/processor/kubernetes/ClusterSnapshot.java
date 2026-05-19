package com.logpod.processor.kubernetes;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/**
 * Represents discovered state of the Kubernetes cluster.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ClusterSnapshot {

    private List<PodInfo> pods;
    private List<String> namespaces;
    private List<ServiceInfo> services;
    private int totalPods;
    private int runningPods;
    private int failedPods;
    private int pendingPods;
    private long capturedAt;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PodInfo {
        private String name;
        private String namespace;
        private String status;         // Running / Pending / Failed / Succeeded / Unknown
        private String phase;
        private String nodeName;
        private String podIp;
        private List<ContainerInfo> containers;
        private Map<String, String> labels;
        private String createdAt;
        private boolean ready;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ContainerInfo {
        private String name;
        private String image;
        private boolean ready;
        private int restartCount;
        private String state; // running / waiting / terminated
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ServiceInfo {
        private String name;
        private String namespace;
        private String type;   // ClusterIP / NodePort / LoadBalancer
        private List<String> ports;
        private String clusterIp;
    }
}
