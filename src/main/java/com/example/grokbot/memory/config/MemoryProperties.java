package com.example.grokbot.memory.config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration of the memory engine ({@code grokbot.memory.*}). Defaults are offline first:
 * deterministic hashing embeddings and an in-memory vector index so the whole platform runs
 * without MongoDB, Milvus or a model provider.
 */
@ConfigurationProperties(prefix = "grokbot.memory")
public class MemoryProperties {

    private Embedding embedding = new Embedding();
    private Vector vector = new Vector();
    private Extraction extraction = new Extraction();
    private Working working = new Working();
    private Ranking ranking = new Ranking();
    private Merge merge = new Merge();
    private Recall recall = new Recall();

    public Embedding getEmbedding() {
        return embedding;
    }

    public void setEmbedding(Embedding embedding) {
        this.embedding = embedding;
    }

    public Vector getVector() {
        return vector;
    }

    public void setVector(Vector vector) {
        this.vector = vector;
    }

    public Extraction getExtraction() {
        return extraction;
    }

    public void setExtraction(Extraction extraction) {
        this.extraction = extraction;
    }

    public Working getWorking() {
        return working;
    }

    public void setWorking(Working working) {
        this.working = working;
    }

    public Ranking getRanking() {
        return ranking;
    }

    public void setRanking(Ranking ranking) {
        this.ranking = ranking;
    }

    public Merge getMerge() {
        return merge;
    }

    public void setMerge(Merge merge) {
        this.merge = merge;
    }

    public Recall getRecall() {
        return recall;
    }

    public void setRecall(Recall recall) {
        this.recall = recall;
    }

    /** Embedding adapter selection. */
    public static class Embedding {
        /** {@code auto} (Spring AI when present, hashing fallback), {@code hashing} or {@code spring-ai}. */
        private String provider = "auto";
        private int dimensions = 512;
        private String modelId = "hashing-512";

        public String getProvider() {
            return provider;
        }

        public void setProvider(String provider) {
            this.provider = provider;
        }

        public int getDimensions() {
            return dimensions;
        }

        public void setDimensions(int dimensions) {
            this.dimensions = dimensions;
        }

        public String getModelId() {
            return modelId;
        }

        public void setModelId(String modelId) {
            this.modelId = modelId;
        }
    }

    /** Vector index selection. */
    public static class Vector {
        /** {@code memory} (default) or {@code milvus}. */
        private String provider = "memory";
        private Milvus milvus = new Milvus();

        public String getProvider() {
            return provider;
        }

        public void setProvider(String provider) {
            this.provider = provider;
        }

        public Milvus getMilvus() {
            return milvus;
        }

        public void setMilvus(Milvus milvus) {
            this.milvus = milvus;
        }
    }

    /** Milvus REST adapter settings (documented data model is in the adapter class). */
    public static class Milvus {
        private String endpoint = "http://localhost:19530";
        private String token = "";
        private String database = "default";
        private String collection = "bot_memory_vectors";
        private String metricType = "COSINE";
        private Duration timeout = Duration.ofSeconds(5);
        private boolean failOpen = true;

        public String getEndpoint() {
            return endpoint;
        }

        public void setEndpoint(String endpoint) {
            this.endpoint = endpoint;
        }

        public String getToken() {
            return token;
        }

        public void setToken(String token) {
            this.token = token;
        }

        public String getDatabase() {
            return database;
        }

        public void setDatabase(String database) {
            this.database = database;
        }

        public String getCollection() {
            return collection;
        }

        public void setCollection(String collection) {
            this.collection = collection;
        }

        public String getMetricType() {
            return metricType;
        }

        public void setMetricType(String metricType) {
            this.metricType = metricType;
        }

        public Duration getTimeout() {
            return timeout;
        }

        public void setTimeout(Duration timeout) {
            this.timeout = timeout;
        }

        public boolean isFailOpen() {
            return failOpen;
        }

        public void setFailOpen(boolean failOpen) {
            this.failOpen = failOpen;
        }
    }

    /** Async extraction worker settings. */
    public static class Extraction {
        private boolean enabled = true;
        private int batchSize = 20;
        private int maxAttempts = 3;
        private int maxMemoriesPerJob = 8;
        private int maxContentChars = 1200;
        private double minImportance = 0.2;
        private Duration llmTimeout = Duration.ofSeconds(20);
        private Duration staleProcessingTimeout = Duration.ofMinutes(10);

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getBatchSize() {
            return batchSize;
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = batchSize;
        }

        public int getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(int maxAttempts) {
            this.maxAttempts = maxAttempts;
        }

        public int getMaxMemoriesPerJob() {
            return maxMemoriesPerJob;
        }

        public void setMaxMemoriesPerJob(int maxMemoriesPerJob) {
            this.maxMemoriesPerJob = maxMemoriesPerJob;
        }

        public int getMaxContentChars() {
            return maxContentChars;
        }

        public void setMaxContentChars(int maxContentChars) {
            this.maxContentChars = maxContentChars;
        }

        public double getMinImportance() {
            return minImportance;
        }

        public void setMinImportance(double minImportance) {
            this.minImportance = minImportance;
        }

        public Duration getLlmTimeout() {
            return llmTimeout;
        }

        public void setLlmTimeout(Duration llmTimeout) {
            this.llmTimeout = llmTimeout;
        }

        public Duration getStaleProcessingTimeout() {
            return staleProcessingTimeout;
        }

        public void setStaleProcessingTimeout(Duration staleProcessingTimeout) {
            this.staleProcessingTimeout = staleProcessingTimeout;
        }
    }

    /** L1 working memory bounds. */
    public static class Working {
        /**
         * {@code auto} (document store when MongoDB persistence is active, otherwise in-memory),
         * {@code memory} or {@code document}.
         */
        private String provider = "auto";
        private int maxItems = 50;
        private Duration ttl = Duration.ofHours(12);

        public String getProvider() {
            return provider;
        }

        public void setProvider(String provider) {
            this.provider = provider;
        }

        public int getMaxItems() {
            return maxItems;
        }

        public void setMaxItems(int maxItems) {
            this.maxItems = maxItems;
        }

        public Duration getTtl() {
            return ttl;
        }

        public void setTtl(Duration ttl) {
            this.ttl = ttl;
        }
    }

    /**
     * Cross-conversation visibility. Semantic facts/preferences may be shared; episodic outcomes
     * and artifact references are conversation-local by default so unrelated tasks cannot steer
     * the current prompt. Pinned memories always bypass these switches.
     */
    public static class Recall {
        private boolean crossConversationEpisodes = false;
        private boolean crossConversationArtifacts = false;

        public boolean isCrossConversationEpisodes() {
            return crossConversationEpisodes;
        }

        public void setCrossConversationEpisodes(boolean crossConversationEpisodes) {
            this.crossConversationEpisodes = crossConversationEpisodes;
        }

        public boolean isCrossConversationArtifacts() {
            return crossConversationArtifacts;
        }

        public void setCrossConversationArtifacts(boolean crossConversationArtifacts) {
            this.crossConversationArtifacts = crossConversationArtifacts;
        }
    }

    /** Fuzzy merge-on-write for near-identical paraphrases. */
    public static class Merge {
        private boolean enabled = true;
        /** Lexical similarity above which two memories of the same layer/type are merged. */
        private double threshold = 0.9;
        /** Recent candidates scanned per write (only for non-L1 layers). */
        private int scan = 200;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public double getThreshold() {
            return threshold;
        }

        public void setThreshold(double threshold) {
            this.threshold = threshold;
        }

        public int getScan() {
            return scan;
        }

        public void setScan(int scan) {
            this.scan = scan;
        }
    }

    /** Recall ranking weights. */
    public static class Ranking {
        private double importanceWeight = 0.5;
        private double similarityWeight = 0.35;
        private double recencyWeight = 0.15;
        private double recencyHalfLifeHours = 72;
        private int candidateMultiplier = 4;
        /** Bounded recent slice scanned for lexical candidates (0 disables the scan). */
        private int lexicalScan = 200;
        /** Enables MMR diversity selection after ranking. */
        private boolean mmrEnabled = true;
        /** MMR relevance/diversity balance (1 = pure relevance). */
        private double mmrLambda = 0.75;
        /** Contents more similar than this are treated as duplicates and dropped. */
        private double dedupeThreshold = 0.85;

        public double getImportanceWeight() {
            return importanceWeight;
        }

        public void setImportanceWeight(double importanceWeight) {
            this.importanceWeight = importanceWeight;
        }

        public double getSimilarityWeight() {
            return similarityWeight;
        }

        public void setSimilarityWeight(double similarityWeight) {
            this.similarityWeight = similarityWeight;
        }

        public double getRecencyWeight() {
            return recencyWeight;
        }

        public void setRecencyWeight(double recencyWeight) {
            this.recencyWeight = recencyWeight;
        }

        public double getRecencyHalfLifeHours() {
            return recencyHalfLifeHours;
        }

        public void setRecencyHalfLifeHours(double recencyHalfLifeHours) {
            this.recencyHalfLifeHours = recencyHalfLifeHours;
        }

        public int getCandidateMultiplier() {
            return candidateMultiplier;
        }

        public void setCandidateMultiplier(int candidateMultiplier) {
            this.candidateMultiplier = candidateMultiplier;
        }

        public int getLexicalScan() {
            return lexicalScan;
        }

        public void setLexicalScan(int lexicalScan) {
            this.lexicalScan = lexicalScan;
        }

        public boolean isMmrEnabled() {
            return mmrEnabled;
        }

        public void setMmrEnabled(boolean mmrEnabled) {
            this.mmrEnabled = mmrEnabled;
        }

        public double getMmrLambda() {
            return mmrLambda;
        }

        public void setMmrLambda(double mmrLambda) {
            this.mmrLambda = mmrLambda;
        }

        public double getDedupeThreshold() {
            return dedupeThreshold;
        }

        public void setDedupeThreshold(double dedupeThreshold) {
            this.dedupeThreshold = dedupeThreshold;
        }
    }
}
