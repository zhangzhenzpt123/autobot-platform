package com.example.grokbot.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Root configuration for the platform (grokbot.*). */
@ConfigurationProperties(prefix = "grokbot")
public class AutoBotProperties {

    private Persistence persistence = new Persistence();
    private Coordination coordination = new Coordination();
    private Agent agent = new Agent();
    private Llm llm = new Llm();
    private Sandbox sandbox = new Sandbox();
    private Artifact artifact = new Artifact();
    private Browser browser = new Browser();
    private Routine routine = new Routine();
    private Approval approval = new Approval();
    private Skills skills = new Skills();
    private Security security = new Security();
    private Task task = new Task();
    private Deliverable deliverable = new Deliverable();

    public Persistence getPersistence() {
        return persistence;
    }

    public void setPersistence(Persistence persistence) {
        this.persistence = persistence;
    }

    public Coordination getCoordination() {
        return coordination;
    }

    public void setCoordination(Coordination coordination) {
        this.coordination = coordination;
    }

    public Agent getAgent() {
        return agent;
    }

    public void setAgent(Agent agent) {
        this.agent = agent;
    }

    public Llm getLlm() {
        return llm;
    }

    public void setLlm(Llm llm) {
        this.llm = llm;
    }

    public Sandbox getSandbox() {
        return sandbox;
    }

    public void setSandbox(Sandbox sandbox) {
        this.sandbox = sandbox;
    }

    public Artifact getArtifact() {
        return artifact;
    }

    public void setArtifact(Artifact artifact) {
        this.artifact = artifact;
    }

    public Browser getBrowser() {
        return browser;
    }

    public void setBrowser(Browser browser) {
        this.browser = browser;
    }

    public Routine getRoutine() {
        return routine;
    }

    public void setRoutine(Routine routine) {
        this.routine = routine;
    }

    public Approval getApproval() {
        return approval;
    }

    public void setApproval(Approval approval) {
        this.approval = approval;
    }

    public Skills getSkills() {
        return skills;
    }

    public void setSkills(Skills skills) {
        this.skills = skills;
    }

    public Security getSecurity() {
        return security;
    }

    public void setSecurity(Security security) {
        this.security = security;
    }

    public Task getTask() {
        return task;
    }

    public void setTask(Task task) {
        this.task = task;
    }

    public Deliverable getDeliverable() {
        return deliverable;
    }

    public void setDeliverable(Deliverable deliverable) {
        this.deliverable = deliverable;
    }

    public static class Persistence {
        private String mode = "memory";

        public String getMode() {
            return mode;
        }

        public void setMode(String mode) {
            this.mode = mode;
        }
    }

    public static class Coordination {
        private String mode = "memory";
        private String redisChannel = "grokbot:events";

        public String getMode() {
            return mode;
        }

        public void setMode(String mode) {
            this.mode = mode;
        }

        public String getRedisChannel() {
            return redisChannel;
        }

        public void setRedisChannel(String redisChannel) {
            this.redisChannel = redisChannel;
        }
    }

    public static class Agent {
        private String framework = "agentscope";
        private int maxConcurrentRuns = 8;
        private java.time.Duration runTimeout = java.time.Duration.ofMinutes(10);
        private int maxIters = 16;
        private boolean fallbackToDeterministic = true;

        public String getFramework() {
            return framework;
        }

        public void setFramework(String framework) {
            this.framework = framework;
        }

        public int getMaxConcurrentRuns() {
            return maxConcurrentRuns;
        }

        public void setMaxConcurrentRuns(int maxConcurrentRuns) {
            this.maxConcurrentRuns = maxConcurrentRuns;
        }

        public java.time.Duration getRunTimeout() {
            return runTimeout;
        }

        public void setRunTimeout(java.time.Duration runTimeout) {
            this.runTimeout = runTimeout;
        }

        public int getMaxIters() {
            return maxIters;
        }

        public void setMaxIters(int maxIters) {
            this.maxIters = maxIters;
        }

        public boolean isFallbackToDeterministic() {
            return fallbackToDeterministic;
        }

        public void setFallbackToDeterministic(boolean fallbackToDeterministic) {
            this.fallbackToDeterministic = fallbackToDeterministic;
        }
    }

    public static class Llm {
        private String provider = "deepseek";
        private String apiKey = "";
        private String baseUrl = "https://api.deepseek.com";
        private String model = "deepseek-chat";
        private double temperature = 0.2;
        private int maxTokens = 2048;
        private String reasoningEffort = "high";

        public String getReasoningEffort() {
            return reasoningEffort;
        }

        public void setReasoningEffort(String reasoningEffort) {
            this.reasoningEffort = reasoningEffort;
        }

        public String getProvider() {
            return provider;
        }

        public void setProvider(String provider) {
            this.provider = provider;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public double getTemperature() {
            return temperature;
        }

        public void setTemperature(double temperature) {
            this.temperature = temperature;
        }

        public int getMaxTokens() {
            return maxTokens;
        }

        public void setMaxTokens(int maxTokens) {
            this.maxTokens = maxTokens;
        }
    }

    public static class Sandbox {
        private String root = System.getProperty("java.io.tmpdir") + "/grokbot-sandbox";
        private java.time.Duration commandTimeout = java.time.Duration.ofSeconds(60);
        private long maxOutputBytes = 262_144;
        private boolean networkEnabled = false;
        private java.util.List<String> allowedHosts = new java.util.ArrayList<>();

        public String getRoot() {
            return root;
        }

        public void setRoot(String root) {
            this.root = root;
        }

        public java.time.Duration getCommandTimeout() {
            return commandTimeout;
        }

        public void setCommandTimeout(java.time.Duration commandTimeout) {
            this.commandTimeout = commandTimeout;
        }

        public long getMaxOutputBytes() {
            return maxOutputBytes;
        }

        public void setMaxOutputBytes(long maxOutputBytes) {
            this.maxOutputBytes = maxOutputBytes;
        }

        public boolean isNetworkEnabled() {
            return networkEnabled;
        }

        public void setNetworkEnabled(boolean networkEnabled) {
            this.networkEnabled = networkEnabled;
        }

        public java.util.List<String> getAllowedHosts() {
            return allowedHosts;
        }

        public void setAllowedHosts(java.util.List<String> allowedHosts) {
            this.allowedHosts = allowedHosts;
        }
    }

    public static class Artifact {
        private String storage = "local";
        private String localRoot = System.getProperty("java.io.tmpdir") + "/grokbot-artifacts";
        private String bucket = "grokbot";
        private String endpoint = "";
        private String region = "us-east-1";
        private String accessKey = "";
        private String secretKey = "";
        /** Public base URL used for local share links (no trailing slash). */
        private String publicBaseUrl = "http://localhost:8080";
        /** Optional public base URL of the S3/KS3 bucket used for s3 share links. */
        private String s3PublicBaseUrl = "";
        /** Default share mode: local | s3. */
        private String shareMode = "local";

        public String getPublicBaseUrl() {
            return publicBaseUrl;
        }

        public void setPublicBaseUrl(String publicBaseUrl) {
            this.publicBaseUrl = publicBaseUrl;
        }

        public String getS3PublicBaseUrl() {
            return s3PublicBaseUrl;
        }

        public void setS3PublicBaseUrl(String s3PublicBaseUrl) {
            this.s3PublicBaseUrl = s3PublicBaseUrl;
        }

        public String getShareMode() {
            return shareMode;
        }

        public void setShareMode(String shareMode) {
            this.shareMode = shareMode;
        }

        public String getStorage() {
            return storage;
        }

        public void setStorage(String storage) {
            this.storage = storage;
        }

        public String getLocalRoot() {
            return localRoot;
        }

        public void setLocalRoot(String localRoot) {
            this.localRoot = localRoot;
        }

        public String getBucket() {
            return bucket;
        }

        public void setBucket(String bucket) {
            this.bucket = bucket;
        }

        public String getEndpoint() {
            return endpoint;
        }

        public void setEndpoint(String endpoint) {
            this.endpoint = endpoint;
        }

        public String getRegion() {
            return region;
        }

        public void setRegion(String region) {
            this.region = region;
        }

        public String getAccessKey() {
            return accessKey;
        }

        public void setAccessKey(String accessKey) {
            this.accessKey = accessKey;
        }

        public String getSecretKey() {
            return secretKey;
        }

        public void setSecretKey(String secretKey) {
            this.secretKey = secretKey;
        }
    }

    public static class Browser {
        private String provider = "http";
        private boolean headless = true;

        public String getProvider() {
            return provider;
        }

        public void setProvider(String provider) {
            this.provider = provider;
        }

        public boolean isHeadless() {
            return headless;
        }

        public void setHeadless(boolean headless) {
            this.headless = headless;
        }
    }

    public static class Routine {
        private boolean enabled = true;
        private java.time.Duration pollInterval = java.time.Duration.ofSeconds(5);
        private int batchSize = 20;
        private String webhookSecret = "";

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public java.time.Duration getPollInterval() {
            return pollInterval;
        }

        public void setPollInterval(java.time.Duration pollInterval) {
            this.pollInterval = pollInterval;
        }

        public int getBatchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }

        public String getWebhookSecret() {
            return webhookSecret;
        }

        public void setWebhookSecret(String webhookSecret) {
            this.webhookSecret = webhookSecret;
        }
    }

    public static class Approval {
        private boolean autoReview = true;
        private java.time.Duration ttl = java.time.Duration.ofMinutes(30);
        private java.time.Duration grantTtl = java.time.Duration.ofDays(7);

        public boolean isAutoReview() {
            return autoReview;
        }

        public void setAutoReview(boolean autoReview) {
            this.autoReview = autoReview;
        }

        public java.time.Duration getTtl() {
            return ttl;
        }

        public void setTtl(java.time.Duration ttl) {
            this.ttl = ttl;
        }

        public java.time.Duration getGrantTtl() {
            return grantTtl;
        }

        public void setGrantTtl(java.time.Duration grantTtl) {
            this.grantTtl = grantTtl;
        }
    }

    public static class Skills {
        private java.util.List<String> locations = new java.util.ArrayList<>(
                java.util.List.of("classpath:skills", "file:./skills"));
        private boolean watch = false;
        /** Directory where console/API-installed skill Markdown files are written. */
        private String installDir = "./skills";

        public String getInstallDir() {
            return installDir;
        }

        public void setInstallDir(String installDir) {
            this.installDir = installDir;
        }

        public java.util.List<String> getLocations() {
            return locations;
        }

        public void setLocations(java.util.List<String> locations) {
            this.locations = locations;
        }

        public boolean isWatch() {
            return watch;
        }

        public void setWatch(boolean watch) {
            this.watch = watch;
        }
    }

    public static class Security {
        private String apiToken = "";
        private String defaultUserId = "demo-user";

        public String getApiToken() {
            return apiToken;
        }

        public void setApiToken(String apiToken) {
            this.apiToken = apiToken;
        }

        public String getDefaultUserId() {
            return defaultUserId;
        }

        public void setDefaultUserId(String defaultUserId) {
            this.defaultUserId = defaultUserId;
        }
    }

    /** Deliverable generation and self-repair settings. */
    public static class Deliverable {
        private Repair repair = new Repair();

        public Repair getRepair() {
            return repair;
        }

        public void setRepair(Repair repair) {
            this.repair = repair;
        }
    }

    /**
     * Validation-failure repair loop: regenerate a deliverable from concrete validation findings
     * before giving up, and optionally polish thin-but-valid documents once.
     */
    public static class Repair {
        private boolean enabled = true;
        private int maxAttempts = 2;
        private boolean polishEnabled = true;
        private int polishThreshold = 70;
        private int maxSourceChars = 12000;
        private java.time.Duration timeout = java.time.Duration.ofSeconds(90);

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public boolean isPolishEnabled() {
            return polishEnabled;
        }

        public void setPolishEnabled(boolean polishEnabled) {
            this.polishEnabled = polishEnabled;
        }

        public int getPolishThreshold() {
            return polishThreshold;
        }

        public void setPolishThreshold(int polishThreshold) {
            this.polishThreshold = polishThreshold;
        }

        public int getMaxSourceChars() {
            return maxSourceChars;
        }

        public void setMaxSourceChars(int maxSourceChars) {
            this.maxSourceChars = maxSourceChars;
        }

        public java.time.Duration getTimeout() {
            return timeout;
        }

        public void setTimeout(java.time.Duration timeout) {
            this.timeout = timeout;
        }
    }

    public static class Task {
        private boolean queueEnabled = true;
        private java.time.Duration pollInterval = java.time.Duration.ofMillis(500);
        private int maxAttempts = 3;
        private java.time.Duration retryBackoff = java.time.Duration.ofSeconds(2);
        private java.time.Duration leaseDuration = java.time.Duration.ofMinutes(2);
        private java.time.Duration heartbeatInterval = java.time.Duration.ofSeconds(20);

        public boolean isQueueEnabled() {
            return queueEnabled;
        }

        public void setQueueEnabled(boolean queueEnabled) {
            this.queueEnabled = queueEnabled;
        }

        public java.time.Duration getPollInterval() {
            return pollInterval;
        }

        public void setPollInterval(java.time.Duration pollInterval) {
            this.pollInterval = pollInterval;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public java.time.Duration getRetryBackoff() {
            return retryBackoff;
        }

        public void setRetryBackoff(java.time.Duration retryBackoff) {
            this.retryBackoff = retryBackoff;
        }

        public java.time.Duration getLeaseDuration() {
            return leaseDuration;
        }

        public void setLeaseDuration(java.time.Duration leaseDuration) {
            this.leaseDuration = leaseDuration;
        }

        public java.time.Duration getHeartbeatInterval() {
            return heartbeatInterval;
        }

        public void setHeartbeatInterval(java.time.Duration heartbeatInterval) {
            this.heartbeatInterval = heartbeatInterval;
        }
    }
}