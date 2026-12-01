package com.example.grokbot.context;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Token/latency budgets of the single context assembler ({@code grokbot.context.*}).
 *
 * <p>All sizes are prompt tokens (estimated by {@code Texts.estimateTokens}); shares are applied to
 * {@link #getMaxTokens()}. The current user request is never part of these budgets: it is rendered
 * verbatim by {@code AgentRuntimeSupport#userPrompt}. Pinned facts are also never compressed.
 */
@ConfigurationProperties(prefix = "grokbot.context")
public class ContextBudgetProperties {

    /** Master switch for the assembler; when false the legacy metadata context is used. */
    private boolean enabled = true;

    /** Total token budget of everything except the current user request. */
    private int maxTokens = 8000;

    /** Smallest useful section; prevents a tiny share from rendering a useless stub. */
    private int minSectionTokens = 120;

    /** Share of the budget reserved for rolling summary + pinned facts. */
    private double summaryShare = 0.16;
    /** Share reserved for the most recent conversation turns. */
    private double recentShare = 0.28;
    /** Share reserved for previous deliverables / artifacts. */
    private double artifactShare = 0.24;
    /** Share reserved for attachments of this and earlier turns. */
    private double attachmentShare = 0.14;
    /** Share reserved for long term memory recall. */
    private double memoryShare = 0.14;
    /** Share reserved for web research sources. */
    private double sourceShare = 0.04;

    /** How many recent messages are loaded for the verbatim window. */
    private int recentMessages = 24;
    /** Per-message head+tail cap before the section budget is applied. */
    private int recentMessageMaxChars = 1600;

    /** Refresh the rolling summary after this many new messages. */
    private int summaryRefreshEveryMessages = 8;
    /** Largest message window summarised in one refresh. */
    private int summaryWindowMessages = 40;
    /** Hard character cap of the stored summary. */
    private int summaryMaxChars = 2400;
    /** Maximum pinned facts kept across turns. */
    private int pinnedFactsMax = 12;
    /** LLM timeout for one summary refresh. */
    private Duration summaryLlmTimeout = Duration.ofSeconds(12);

    /** Maximum artifacts rendered with a digest; remaining ids are still listed. */
    private int artifactMaxItems = 3;
    private int artifactHeadChars = 1800;
    private int artifactTailChars = 900;
    private int artifactOutlineLines = 18;
    /** Do not download artifacts larger than this for prompt context. */
    private int artifactMaxBytes = 512_000;

    /** Maximum attachments rendered with an excerpt; remaining ids are still listed. */
    private int attachmentMaxItems = 8;
    private int attachmentHeadChars = 1200;
    private int attachmentTailChars = 600;
    private int attachmentSummaryChars = 400;

    /** Maximum long term memories recalled for one prompt. */
    private int memoryLimit = 12;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getMaxTokens() {
        return maxTokens;
    }

    public void setMaxTokens(int maxTokens) {
        this.maxTokens = maxTokens;
    }

    public int getMinSectionTokens() {
        return minSectionTokens;
    }

    public void setMinSectionTokens(int minSectionTokens) {
        this.minSectionTokens = minSectionTokens;
    }

    public double getSummaryShare() {
        return summaryShare;
    }

    public void setSummaryShare(double summaryShare) {
        this.summaryShare = summaryShare;
    }

    public double getRecentShare() {
        return recentShare;
    }

    public void setRecentShare(double recentShare) {
        this.recentShare = recentShare;
    }

    public double getArtifactShare() {
        return artifactShare;
    }

    public void setArtifactShare(double artifactShare) {
        this.artifactShare = artifactShare;
    }

    public double getAttachmentShare() {
        return attachmentShare;
    }

    public void setAttachmentShare(double attachmentShare) {
        this.attachmentShare = attachmentShare;
    }

    public double getMemoryShare() {
        return memoryShare;
    }

    public void setMemoryShare(double memoryShare) {
        this.memoryShare = memoryShare;
    }

    public double getSourceShare() {
        return sourceShare;
    }

    public void setSourceShare(double sourceShare) {
        this.sourceShare = sourceShare;
    }

    public int getRecentMessages() {
        return recentMessages;
    }

    public void setRecentMessages(int recentMessages) {
        this.recentMessages = recentMessages;
    }

    public int getRecentMessageMaxChars() {
        return recentMessageMaxChars;
    }

    public void setRecentMessageMaxChars(int recentMessageMaxChars) {
        this.recentMessageMaxChars = recentMessageMaxChars;
    }

    public int getSummaryRefreshEveryMessages() {
        return summaryRefreshEveryMessages;
    }

    public void setSummaryRefreshEveryMessages(int summaryRefreshEveryMessages) {
        this.summaryRefreshEveryMessages = summaryRefreshEveryMessages;
    }

    public int getSummaryWindowMessages() {
        return summaryWindowMessages;
    }

    public void setSummaryWindowMessages(int summaryWindowMessages) {
        this.summaryWindowMessages = summaryWindowMessages;
    }

    public int getSummaryMaxChars() {
        return summaryMaxChars;
    }

    public void setSummaryMaxChars(int summaryMaxChars) {
        this.summaryMaxChars = summaryMaxChars;
    }

    public int getPinnedFactsMax() {
        return pinnedFactsMax;
    }

    public void setPinnedFactsMax(int pinnedFactsMax) {
        this.pinnedFactsMax = pinnedFactsMax;
    }

    public Duration getSummaryLlmTimeout() {
        return summaryLlmTimeout;
    }

    public void setSummaryLlmTimeout(Duration summaryLlmTimeout) {
        this.summaryLlmTimeout = summaryLlmTimeout;
    }

    public int getArtifactMaxItems() {
        return artifactMaxItems;
    }

    public void setArtifactMaxItems(int artifactMaxItems) {
        this.artifactMaxItems = artifactMaxItems;
    }

    public int getArtifactHeadChars() {
        return artifactHeadChars;
    }

    public void setArtifactHeadChars(int artifactHeadChars) {
        this.artifactHeadChars = artifactHeadChars;
    }

    public int getArtifactTailChars() {
        return artifactTailChars;
    }

    public void setArtifactTailChars(int artifactTailChars) {
        this.artifactTailChars = artifactTailChars;
    }

    public int getArtifactOutlineLines() {
        return artifactOutlineLines;
    }

    public void setArtifactOutlineLines(int artifactOutlineLines) {
        this.artifactOutlineLines = artifactOutlineLines;
    }

    public int getArtifactMaxBytes() {
        return artifactMaxBytes;
    }

    public void setArtifactMaxBytes(int artifactMaxBytes) {
        this.artifactMaxBytes = artifactMaxBytes;
    }

    public int getAttachmentMaxItems() {
        return attachmentMaxItems;
    }

    public void setAttachmentMaxItems(int attachmentMaxItems) {
        this.attachmentMaxItems = attachmentMaxItems;
    }

    public int getAttachmentHeadChars() {
        return attachmentHeadChars;
    }

    public void setAttachmentHeadChars(int attachmentHeadChars) {
        this.attachmentHeadChars = attachmentHeadChars;
    }

    public int getAttachmentTailChars() {
        return attachmentTailChars;
    }

    public void setAttachmentTailChars(int attachmentTailChars) {
        this.attachmentTailChars = attachmentTailChars;
    }

    public int getAttachmentSummaryChars() {
        return attachmentSummaryChars;
    }

    public void setAttachmentSummaryChars(int attachmentSummaryChars) {
        this.attachmentSummaryChars = attachmentSummaryChars;
    }

    public int getMemoryLimit() {
        return memoryLimit;
    }

    public void setMemoryLimit(int memoryLimit) {
        this.memoryLimit = memoryLimit;
    }
}
