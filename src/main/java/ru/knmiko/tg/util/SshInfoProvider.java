package ru.knmiko.tg.util;

import net.minecraft.server.MinecraftServer;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Поставщик SSH-данных для секретной команды.
 *
 * Данные НЕ хранятся в конфиге — они «получаются» в рантайме:
 *   - хост: переменная KNIKOT_SSH_HOST → либо IP сервера (server-ip) → либо внешний IP (api.ipify.org) → либо локальный адрес;
 *   - порт/юзер/заметка: из переменных окружения (KNIKOT_SSH_PORT / KNIKOT_SSH_USER / KNIKOT_SSH_NOTE).
 *
 * Так в конфигах нет ничего секретного, а игрок получает актуальные данные подключения.
 */
public final class SshInfoProvider {

    private SshInfoProvider() {
    }

    public static String getHost(MinecraftServer server) {
        String h = env("KNIKOT_SSH_HOST");
        if (h != null) return h;

        if (server != null) {
            String ip = server.getLocalIp();
            if (ip != null && !ip.isBlank()) return ip.trim();
        }

        String ext = fetchExternalIp();
        if (ext != null) return ext;

        return localAddress();
    }

    public static int getPort() {
        return parseIntEnv("KNIKOT_SSH_PORT", 22);
    }

    public static String getUser() {
        return orEnv("KNIKOT_SSH_USER", "root");
    }

    public static String getNote() {
        return orEnv("KNIKOT_SSH_NOTE", "");
    }

    private static String fetchExternalIp() {
        try {
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    .build();
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.ipify.org"))
                    .timeout(Duration.ofSeconds(5))
                    .GET()
                    .build();
            HttpResponse<String> resp = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 200 && resp.body() != null && !resp.body().isBlank()) {
                return resp.body().trim();
            }
        } catch (Exception ignored) {
            // нет интернета до ipify — откатимся на локальный адрес
        }
        return null;
    }

    private static String localAddress() {
        try {
            return InetAddress.getLocalHost().getHostAddress();
        } catch (Exception e) {
            return "127.0.0.1";
        }
    }

    private static String env(String key) {
        String v = System.getenv(key);
        return (v == null || v.isBlank()) ? null : v.trim();
    }

    private static String orEnv(String key, String def) {
        String v = env(key);
        return v == null ? def : v;
    }

    private static int parseIntEnv(String key, int def) {
        String v = env(key);
        if (v == null) return def;
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
