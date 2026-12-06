package com.cogniatlas.engine;

import com.cogniatlas.domain.KnowledgeModels.SourceChunk;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Semantic Markdown / plain-text chunker for Document-to-DAG GraphRAG extraction
 * plus strict SSRF URL guard for external learning links.
 */
@Component
public class DocumentChunker {

    private static final Pattern HEADING_PATTERN = Pattern.compile("^(#{1,4})\\s+(.+)$");
    private static final int MAX_CHUNK_CHARS = 900;
    private static final int MAX_CHUNKS = 20;

    public List<SourceChunk> chunk(String rawText, String fallbackTitle) {
        if (rawText == null || rawText.isBlank()) {
            return List.of();
        }
        String normalized = rawText.replace("\r\n", "\n").trim();
        String[] lines = normalized.split("\n");

        List<Section> sections = new ArrayList<>();
        String currentHeading = (fallbackTitle == null || fallbackTitle.isBlank()) ? "核心导读" : fallbackTitle.trim();
        StringBuilder buf = new StringBuilder();

        for (String line : lines) {
            Matcher m = HEADING_PATTERN.matcher(line.trim());
            if (m.matches()) {
                if (!buf.toString().isBlank()) {
                    sections.add(new Section(currentHeading, buf.toString().trim()));
                    buf.setLength(0);
                }
                currentHeading = m.group(2).trim();
            } else {
                buf.append(line).append("\n");
            }
        }
        if (!buf.toString().isBlank()) {
            sections.add(new Section(currentHeading, buf.toString().trim()));
        }

        // Split oversized sections along paragraph boundaries
        List<SourceChunk> chunks = new ArrayList<>();
        int idx = 1;
        for (Section sec : sections) {
            if (chunks.size() >= MAX_CHUNKS) {
                break;
            }
            if (sec.body().length() <= MAX_CHUNK_CHARS) {
                chunks.add(new SourceChunk(formatId(idx++), sec.heading(), sec.body(), sec.body().length()));
                continue;
            }
            String[] paras = sec.body().split("\n\\s*\n");
            StringBuilder part = new StringBuilder();
            int partNo = 1;
            for (String para : paras) {
                if (part.length() + para.length() + 2 > MAX_CHUNK_CHARS && part.length() > 0) {
                    if (chunks.size() >= MAX_CHUNKS) break;
                    String content = part.toString().trim();
                    chunks.add(new SourceChunk(formatId(idx++), sec.heading() + " (" + partNo++ + ")", content, content.length()));
                    part.setLength(0);
                }
                if (para.length() > MAX_CHUNK_CHARS) {
                    int pos = 0;
                    while (pos < para.length() && chunks.size() < MAX_CHUNKS) {
                        int end = Math.min(para.length(), pos + MAX_CHUNK_CHARS);
                        String slice = para.substring(pos, end).trim();
                        if (!slice.isEmpty()) {
                            chunks.add(new SourceChunk(formatId(idx++), sec.heading() + " (" + partNo++ + ")", slice, slice.length()));
                        }
                        pos = end;
                    }
                } else {
                    if (part.length() > 0) part.append("\n\n");
                    part.append(para.trim());
                }
            }
            if (part.length() > 0 && chunks.size() < MAX_CHUNKS) {
                String content = part.toString().trim();
                chunks.add(new SourceChunk(formatId(idx++), sec.heading() + (partNo > 1 ? " (" + partNo + ")" : ""), content, content.length()));
            }
        }

        return chunks;
    }

    /**
     * Filters and validates user-supplied external links against SSRF & credential-leak risks.
     */
    public List<String> sanitizeExternalUrls(List<String> rawUrls) {
        if (rawUrls == null || rawUrls.isEmpty()) {
            return List.of();
        }
        List<String> safe = new ArrayList<>();
        for (String raw : rawUrls) {
            if (raw == null || raw.isBlank()) continue;
            String trimmed = raw.trim();
            if (isSafeExternalHttpUrl(trimmed) && !safe.contains(trimmed)) {
                safe.add(trimmed);
                if (safe.size() >= 20) break;
            }
        }
        return safe;
    }

    public boolean isSafeExternalHttpUrl(String url) {
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme();
            if (scheme == null || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) {
                return false;
            }
            if (uri.getUserInfo() != null) {
                return false;
            }
            String host = uri.getHost();
            if (host == null || host.isBlank()) {
                return false;
            }
            String lower = host.toLowerCase(Locale.ROOT);
            if (lower.equals("localhost") || lower.endsWith(".local") || lower.endsWith(".internal")
                    || lower.equals("metadata.google.internal")) {
                return false;
            }
            if (isBlockedIpLiteral(lower)) {
                return false;
            }
            // If host is a literal IP, also verify InetAddress classification without external DNS hang
            if (lower.matches("^[0-9.]+$") || lower.contains(":")) {
                InetAddress addr = InetAddress.getByName(lower);
                if (addr.isAnyLocalAddress() || addr.isLoopbackAddress()
                        || addr.isLinkLocalAddress() || addr.isSiteLocalAddress()
                        || addr.isMulticastAddress()) {
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isBlockedIpLiteral(String host) {
        String h = host.replace("[", "").replace("]", "");
        return h.equals("::1")
                || h.equals("0.0.0.0")
                || h.startsWith("127.")
                || h.startsWith("10.")
                || h.startsWith("169.254.")
                || h.startsWith("192.168.")
                || h.matches("^172\\.(1[6-9]|2[0-9]|3[0-1])\\..*")
                || h.startsWith("fc") || h.startsWith("fd") || h.startsWith("fe80");
    }

    private String formatId(int idx) {
        return String.format("C%02d", idx);
    }

    private record Section(String heading, String body) {}
}
