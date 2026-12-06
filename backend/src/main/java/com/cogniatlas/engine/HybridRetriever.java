package com.cogniatlas.engine;

import com.cogniatlas.domain.KnowledgeModels.SourceChunk;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Lightweight Production Hybrid RAG Retriever (zero external vector DB dependency):
 * - Sparse lexical retrieval: Okapi BM25 (k1=1.5, b=0.75) over CJK + ASCII tokens
 * - Dense-like character-bigram TF cosine similarity (resilient to Chinese phrasing variants)
 * - Reciprocal Rank Fusion (RRF, k=60) combining both rankings for Top-K grounded context
 */
@Component
public class HybridRetriever {

    private static final double BM25_K1 = 1.5;
    private static final double BM25_B = 0.75;
    private static final int RRF_K = 60;

    public record ScoredChunk(
            SourceChunk chunk,
            double rrfScore,
            double bm25Score,
            double vectorScore
    ) {}

    public List<ScoredChunk> retrieve(String query, List<SourceChunk> chunks, int topK) {
        if (chunks == null || chunks.isEmpty() || topK <= 0) {
            return List.of();
        }
        if (query == null || query.isBlank()) {
            return chunks.stream()
                    .limit(topK)
                    .map(c -> new ScoredChunk(c, 1.0, 0.0, 0.0))
                    .toList();
        }

        // Exact chunk_id lookup shortcut (e.g. when Feynman Agent calls lookup_source_chunk("C02"))
        String trimmedQuery = query.trim().toUpperCase(Locale.ROOT);
        for (SourceChunk c : chunks) {
            if (c.chunkId().equalsIgnoreCase(trimmedQuery)) {
                return List.of(new ScoredChunk(c, 1.0, 10.0, 1.0));
            }
        }

        int n = chunks.size();
        List<List<String>> docTokens = new ArrayList<>(n);
        List<Map<String, Integer>> docBigrams = new ArrayList<>(n);
        Map<String, Integer> df = new HashMap<>();
        double totalLen = 0.0;

        for (SourceChunk c : chunks) {
            String fullText = (c.heading() == null ? "" : c.heading() + " " + c.heading() + " ")
                    + (c.content() == null ? "" : c.content());
            List<String> tokens = tokenize(fullText);
            docTokens.add(tokens);
            totalLen += tokens.size();

            Set<String> unique = new HashSet<>(tokens);
            for (String t : unique) {
                df.merge(t, 1, Integer::sum);
            }
            docBigrams.add(bigramCounts(fullText));
        }
        double avgdl = Math.max(1.0, totalLen / n);

        List<String> queryTokens = tokenize(query);
        Map<String, Integer> queryBigrams = bigramCounts(query);

        double[] bm25Scores = new double[n];
        double[] vecScores = new double[n];

        for (int i = 0; i < n; i++) {
            bm25Scores[i] = computeBm25(queryTokens, docTokens.get(i), df, n, avgdl);
            vecScores[i] = cosineSimilarity(queryBigrams, docBigrams.get(i));
        }

        // Rank indices for BM25 and vector similarity separately
        Integer[] bm25Order = sortedIndicesDesc(bm25Scores);
        Integer[] vecOrder = sortedIndicesDesc(vecScores);

        double[] rrfScores = new double[n];
        for (int rank = 0; rank < n; rank++) {
            int bmIdx = bm25Order[rank];
            int vcIdx = vecOrder[rank];
            if (bm25Scores[bmIdx] > 0.0) {
                rrfScores[bmIdx] += 1.0 / (RRF_K + rank + 1);
            }
            if (vecScores[vcIdx] > 0.0) {
                rrfScores[vcIdx] += 1.0 / (RRF_K + rank + 1);
            }
        }

        List<ScoredChunk> results = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            results.add(new ScoredChunk(
                    chunks.get(i),
                    round4(rrfScores[i]),
                    round4(bm25Scores[i]),
                    round4(vecScores[i])
            ));
        }
        results.sort(Comparator.comparingDouble(ScoredChunk::rrfScore)
                .thenComparingDouble(ScoredChunk::bm25Score)
                .reversed());

        return results.stream().limit(topK).toList();
    }

    private double computeBm25(List<String> queryTokens, List<String> docTokens,
                               Map<String, Integer> df, int totalDocs, double avgdl) {
        if (queryTokens.isEmpty() || docTokens.isEmpty()) return 0.0;
        Map<String, Integer> tf = new HashMap<>();
        for (String t : docTokens) {
            tf.merge(t, 1, Integer::sum);
        }
        double score = 0.0;
        int dl = docTokens.size();
        for (String qt : new LinkedHashSet<>(queryTokens)) {
            int freq = tf.getOrDefault(qt, 0);
            if (freq == 0) continue;
            int docFreq = df.getOrDefault(qt, 0);
            double idf = Math.log(1.0 + (totalDocs - docFreq + 0.5) / (docFreq + 0.5));
            double numer = freq * (BM25_K1 + 1.0);
            double denom = freq + BM25_K1 * (1.0 - BM25_B + BM25_B * (dl / avgdl));
            score += idf * (numer / denom);
        }
        return score;
    }

    private double cosineSimilarity(Map<String, Integer> a, Map<String, Integer> b) {
        if (a.isEmpty() || b.isEmpty()) return 0.0;
        double dot = 0.0;
        double normA = 0.0;
        double normB = 0.0;
        for (var e : a.entrySet()) {
            normA += (double) e.getValue() * e.getValue();
            Integer bv = b.get(e.getKey());
            if (bv != null) {
                dot += (double) e.getValue() * bv;
            }
        }
        for (int v : b.values()) {
            normB += (double) v * v;
        }
        if (normA == 0.0 || normB == 0.0) return 0.0;
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    private List<String> tokenize(String text) {
        if (text == null || text.isBlank()) return List.of();
        String lower = text.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        StringBuilder asciiWord = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-') {
                asciiWord.append(c);
            } else {
                if (asciiWord.length() >= 2) {
                    out.add(asciiWord.toString());
                }
                asciiWord.setLength(0);
                if (Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN) {
                    out.add(String.valueOf(c));
                    if (i + 1 < lower.length()
                            && Character.UnicodeScript.of(lower.charAt(i + 1)) == Character.UnicodeScript.HAN) {
                        out.add(lower.substring(i, i + 2));
                    }
                }
            }
        }
        if (asciiWord.length() >= 2) {
            out.add(asciiWord.toString());
        }
        return out;
    }

    private Map<String, Integer> bigramCounts(String text) {
        if (text == null) return Map.of();
        String cleaned = text.toLowerCase(Locale.ROOT)
                .replaceAll("[\\s\\p{Punct}，。、；：“”‘’（）()【】《》]+", "");
        if (cleaned.length() < 2) return Map.of();
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < cleaned.length() - 1; i++) {
            counts.merge(cleaned.substring(i, i + 2), 1, Integer::sum);
        }
        return counts;
    }

    private Integer[] sortedIndicesDesc(double[] scores) {
        Integer[] idx = new Integer[scores.length];
        for (int i = 0; i < scores.length; i++) idx[i] = i;
        Arrays.sort(idx, (a, b) -> Double.compare(scores[b], scores[a]));
        return idx;
    }

    private double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}
