package com.lifesteal.client;

import com.lifesteal.Lifesteal;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Downloads each player's skin face (8x8 pixels, helmet layer included) once and keeps it in memory.
 * The faces are drawn pixel-by-pixel with fill(), so no texture registration is needed.
 */
public final class FaceCache {
    private FaceCache() {}

    private static final int[] FAILED = new int[0];
    private static final int[] LOADING = new int[0];
    private static final Map<String, int[]> FACES = new ConcurrentHashMap<>();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private static final ExecutorService POOL = Executors.newFixedThreadPool(3, r -> {
        Thread t = new Thread(r, "lifesteal-face-loader");
        t.setDaemon(true);
        return t;
    });

    /** @return 64 ARGB pixels (row-major 8x8), an empty array if the download failed, or null while loading. */
    public static int[] get(String name) {
        String key = name.toLowerCase();
        int[] face = FACES.get(key);
        if (face == LOADING) return null;
        if (face != null) return face; // 64 pixels, or an empty array if the download failed
        if (FACES.putIfAbsent(key, LOADING) == null) {
            POOL.submit(() -> load(name, key));
        }
        return null;
    }

    private static void load(String name, String key) {
        try {
            String url = "https://minotar.net/helm/" + URLEncoder.encode(name, StandardCharsets.UTF_8) + "/32.png";
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(10))
                    .header("User-Agent", "LifestealStoryMode")
                    .build();
            HttpResponse<InputStream> res = HTTP.send(req, HttpResponse.BodyHandlers.ofInputStream());
            if (res.statusCode() != 200) throw new IllegalStateException("HTTP " + res.statusCode());
            BufferedImage img;
            try (InputStream in = res.body()) {
                img = ImageIO.read(in);
            }
            if (img == null) throw new IllegalStateException("not an image");
            int[] px = new int[64];
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 8; x++) {
                    int sx = x * img.getWidth() / 8 + img.getWidth() / 16;
                    int sy = y * img.getHeight() / 8 + img.getHeight() / 16;
                    px[y * 8 + x] = 0xFF000000 | img.getRGB(sx, sy);
                }
            }
            FACES.put(key, px);
        } catch (Exception e) {
            Lifesteal.LOGGER.warn("Could not load face for {}: {}", name, e.toString());
            FACES.put(key, FAILED);
        }
    }
}
