package com.example.chatbot.landingpage.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.http.*;

import java.util.*;

@Service
public class ChatService {

        @Value("${chatbot.api.key}")
        private String apiKey;

        @Value("${chatbot.api.url}")
        private String apiUrl;

        // Simple in-memory knowledge base
        private final List<String> docs = new ArrayList<>();
        private final List<Map<String, Integer>> docTfs = new ArrayList<>();
        private final Set<String> vocabulary = new HashSet<>();

        public ChatService() {
                // load knowledge base from resources (attempt doc* and topic files)
                String[] candidates = new String[]{
                        "knowledge/doc1.txt","knowledge/doc2.txt","knowledge/doc3.txt",
                        "knowledge/sd_basics.txt","knowledge/smp_basics.txt","knowledge/sma_basics.txt",
                        "knowledge/math_faq.txt","knowledge/science_faq.txt"
                };
                for (String p : candidates) {
                        String c = loadResource(p);
                        if (c != null && !c.isBlank()) docs.add(c);
                }
                // preprocess docs (term frequencies)
                for (String d : docs) {
                        Map<String, Integer> tf = new HashMap<>();
                        for (String token : tokenize(d)) {
                                vocabulary.add(token);
                                tf.put(token, tf.getOrDefault(token, 0) + 1);
                        }
                        docTfs.add(tf);
                }
        }

        private String loadResource(String path) {
                try (var in = Thread.currentThread().getContextClassLoader().getResourceAsStream(path);
                         var isr = new java.io.InputStreamReader(in);
                         var br = new java.io.BufferedReader(isr)) {
                        StringBuilder sb = new StringBuilder();
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line).append('\n');
                        return sb.toString().trim();
                } catch (Exception e) {
                        return "";
                }
        }

        private List<String> tokenize(String text) {
                return Arrays.stream(text.toLowerCase().split("\\W+"))
                                .filter(s -> s.length() > 0)
                                .toList();
        }

    public String chat(String userMessage) {
                // Validate API key
                if (apiKey == null || apiKey.trim().isEmpty()) {
                        return "Error: API key tidak dikonfigurasi. Silakan set CHATBOT_API_KEY di environment variable.";
                }

                // 1) Retrieve top-k docs relevant to the user message
                List<Integer> top = retrieveTopK(userMessage, 2);

                StringBuilder context = new StringBuilder();
                for (int idx : top) {
                        context.append("[Knowledge " + (idx+1) + "]\n");
                        context.append(docs.get(idx)).append("\n---\n");
                }

                // 2) Build prompt including retrieved context (RAG)
                String systemPrompt = "You are an assistant that answers user questions using the provided knowledge. " +
                                "If the answer is not in the knowledge, say you don't know and try to give a short helpful suggestion. " +
                                "Cite the knowledge chunks when relevant.";

                RestTemplate restTemplate = new RestTemplate();

                HttpHeaders headers = new HttpHeaders();
                headers.setContentType(MediaType.APPLICATION_JSON);
                headers.setBearerAuth(apiKey);

                Map<String, Object> body = new HashMap<>();
                body.put("model", "mistral-small");

                List<Map<String, String>> messages = new ArrayList<>();
                messages.add(Map.of(
                                "role", "system",
                                "content", systemPrompt + "\n\nContext:\n" + context.toString()
                ));
                messages.add(Map.of(
                                "role", "user",
                                "content", userMessage
                ));

                body.put("messages", messages);

                HttpEntity<Map<String, Object>> request = new HttpEntity<>(body, headers);

                try {
                        ResponseEntity<Map> response = restTemplate.postForEntity(apiUrl, request, Map.class);

                        if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                                List<Map> choices = (List<Map>) response.getBody().get("choices");
                                if (choices != null && !choices.isEmpty()) {
                                        Map message = (Map) choices.get(0).get("message");
                                        return message.get("content").toString();
                                }
                        }
                        return "Maaf, terjadi kesalahan pada sistem. Silakan coba lagi.";
                } catch (Exception e) {
                        System.err.println("Chat error: " + e.getMessage());
                        e.printStackTrace();
                        return "Error: " + e.getMessage();
                }
    }

        // Very small retrieval using TF cosine similarity
        private List<Integer> retrieveTopK(String query, int k) {
                List<String> qTokens = tokenize(query);
                Map<String, Integer> qTf = new HashMap<>();
                for (String t : qTokens) qTf.put(t, qTf.getOrDefault(t, 0)+1);

                double[] qVec = toVector(qTf);
                PriorityQueue<Map.Entry<Integer, Double>> pq = new PriorityQueue<>(Map.Entry.comparingByValue());

                for (int i = 0; i < docTfs.size(); i++) {
                        double[] dVec = toVector(docTfs.get(i));
                        double score = cosine(qVec, dVec);
                        pq.offer(new AbstractMap.SimpleEntry<>(i, score));
                        if (pq.size() > k) pq.poll();
                }
                List<Integer> out = new ArrayList<>();
                while (!pq.isEmpty()) out.add(0, pq.poll().getKey());
                return out;
        }

        private double[] toVector(Map<String, Integer> tf) {
                double[] v = new double[vocabulary.size()];
                List<String> vocab = new ArrayList<>(vocabulary);
                for (int i = 0; i < vocab.size(); i++) {
                        v[i] = tf.getOrDefault(vocab.get(i), 0);
                }
                return v;
        }

        private double cosine(double[] a, double[] b) {
                double na = 0, nb = 0, dot = 0;
                for (int i = 0; i < a.length; i++) {
                        dot += a[i] * b[i];
                        na += a[i]*a[i];
                        nb += b[i]*b[i];
                }
                if (na==0 || nb==0) return 0.0;
                return dot / (Math.sqrt(na)*Math.sqrt(nb));
        }

        // Optional simple FAQ fallback for common short questions
        private String faqFallback(String query) {
                String q = query.toLowerCase();
                if (q.contains("luas") && q.contains("segitiga")) return "Rumus luas segitiga adalah 0.5 × alas × tinggi.";
                if (q.contains("fotosintesis")) return "Fotosintesis adalah proses tumbuhan mengubah cahaya matahari menjadi energi (glukosa) dan menghasilkan oksigen.";
                if (q.contains("hukum newton") || q.contains("newton i")) return "Hukum Newton I: benda akan tetap diam atau bergerak lurus beraturan jika resultan gaya pada benda adalah nol.";
                if (q.matches(".*\\b1\\+1\\b.*") || q.contains("1+1")) return "1 + 1 = 2.";
                return null;
        }
}
