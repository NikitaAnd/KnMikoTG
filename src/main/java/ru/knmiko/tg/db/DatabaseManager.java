package ru.knmiko.tg.db;

import ru.knmiko.tg.util.Log;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Map;
import java.util.UUID;

/**
 * Постоянное хранилище привязок в SQLite (config/knmikotg.db).
 */
public class DatabaseManager {

    private static final Path DB_PATH = Paths.get("config", "knmikotg.db");
    private final String jdbcUrl;

    public DatabaseManager() {
        this.jdbcUrl = "jdbc:sqlite:" + DB_PATH.toAbsolutePath();
        init();
    }

    private void init() {
        try {
            if (!Files.exists(DB_PATH.getParent())) {
                Files.createDirectories(DB_PATH.getParent());
            }
            try (Connection c = DriverManager.getConnection(jdbcUrl);
                 Statement st = c.createStatement()) {
                st.execute("""
                    CREATE TABLE IF NOT EXISTS bindings (
                        uuid TEXT PRIMARY KEY,
                        tg_user_id INTEGER UNIQUE NOT NULL,
                        chat_id INTEGER UNIQUE NOT NULL,
                        created_at INTEGER NOT NULL
                    )
                """);
                st.execute("""
                    CREATE TABLE IF NOT EXISTS sessions (
                        uuid TEXT PRIMARY KEY,
                        ip TEXT NOT NULL,
                        expires_at INTEGER NOT NULL
                    )
                """);
            }
        } catch (Exception e) {
            Log.error("§cОшибка инициализации SQLite: %s", e.getMessage());
        }
    }

    public void loadAll(Map<UUID, Long> chatByUuid,
                        Map<Long, UUID> uuidByChat,
                        Map<UUID, Long> tgUserByUuid,
                        Map<Long, UUID> uuidByTgUser) {
        String sql = "SELECT uuid, tg_user_id, chat_id FROM bindings";
        try (Connection c = DriverManager.getConnection(jdbcUrl);
             PreparedStatement ps = c.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            int count = 0;
            while (rs.next()) {
                UUID uuid = UUID.fromString(rs.getString("uuid"));
                long tgUserId = rs.getLong("tg_user_id");
                long chatId = rs.getLong("chat_id");
                chatByUuid.put(uuid, chatId);
                uuidByChat.put(chatId, uuid);
                tgUserByUuid.put(uuid, tgUserId);
                uuidByTgUser.put(tgUserId, uuid);
                count++;
            }
            Log.info("§aSQLite: загружено привязок: %d", count);
        } catch (Exception e) {
            Log.error("§cОшибка загрузки привязок из SQLite: %s", e.getMessage());
        }
    }

    public void saveBinding(UUID uuid, long tgUserId, long chatId) {
        String del = "DELETE FROM bindings WHERE uuid = ? OR tg_user_id = ? OR chat_id = ?";
        String ins = "INSERT INTO bindings (uuid, tg_user_id, chat_id, created_at) VALUES (?, ?, ?, ?)";
        try (Connection c = DriverManager.getConnection(jdbcUrl)) {
            c.setAutoCommit(false);
            try (PreparedStatement psDel = c.prepareStatement(del);
                 PreparedStatement psIns = c.prepareStatement(ins)) {
                psDel.setString(1, uuid.toString());
                psDel.setLong(2, tgUserId);
                psDel.setLong(3, chatId);
                psDel.executeUpdate();

                psIns.setString(1, uuid.toString());
                psIns.setLong(2, tgUserId);
                psIns.setLong(3, chatId);
                psIns.setLong(4, System.currentTimeMillis());
                psIns.executeUpdate();
                c.commit();
            } catch (Exception e) {
                c.rollback();
                throw e;
            }
        } catch (Exception e) {
            Log.error("§cОшибка сохранения привязки в SQLite: %s", e.getMessage());
        }
    }

    public void deleteBinding(UUID uuid) {
        String sql = "DELETE FROM bindings WHERE uuid = ?";
        try (Connection c = DriverManager.getConnection(jdbcUrl);
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.executeUpdate();
        } catch (Exception e) {
            Log.error("§cОшибка удаления привязки из SQLite: %s", e.getMessage());
        }
    }

    public void loadSessions(Map<UUID, Long> sessions, Map<String, Long> ipSessions) {
        long now = System.currentTimeMillis();
        String sql = "SELECT uuid, ip, expires_at FROM sessions WHERE expires_at > ?";
        try (Connection c = DriverManager.getConnection(jdbcUrl);
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, now);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID uuid = UUID.fromString(rs.getString("uuid"));
                    String ip = rs.getString("ip");
                    long exp = rs.getLong("expires_at");
                    sessions.put(uuid, exp);
                    if (ip != null && !ip.isEmpty()) {
                        ipSessions.merge(ip, exp, Math::max);
                    }
                }
            }
        } catch (Exception e) {
            Log.error("§cОшибка загрузки сессий из SQLite: %s", e.getMessage());
        }
    }

    public void saveSession(UUID uuid, String ip, long expiresAt) {
        String sql = "INSERT OR REPLACE INTO sessions (uuid, ip, expires_at) VALUES (?, ?, ?)";
        try (Connection c = DriverManager.getConnection(jdbcUrl);
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, ip == null ? "" : ip);
            ps.setLong(3, expiresAt);
            ps.executeUpdate();
        } catch (Exception e) {
            Log.error("§cОшибка сохранения сессии в SQLite: %s", e.getMessage());
        }
    }

    public void deleteSession(UUID uuid) {
        String sql = "DELETE FROM sessions WHERE uuid = ?";
        try (Connection c = DriverManager.getConnection(jdbcUrl);
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.executeUpdate();
        } catch (Exception e) {
            Log.error("§cОшибка удаления сессии из SQLite: %s", e.getMessage());
        }
    }

    public boolean hasPassword(UUID uuid) {
        return getPasswordHash(uuid) != null;
    }

    public String getPasswordHash(UUID uuid) {
        String sql = "SELECT password_hash FROM passwords WHERE uuid = ?";
        try (Connection c = DriverManager.getConnection(jdbcUrl);
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return rs.getString("password_hash");
            }
        } catch (Exception e) {
            Log.error("§cОшибка чтения пароля из SQLite: %s", e.getMessage());
        }
        return null;
    }

    public void savePassword(UUID uuid, String passwordHash) {
        String sql = "INSERT OR REPLACE INTO passwords (uuid, password_hash, created_at) VALUES (?, ?, ?)";
        try (Connection c = DriverManager.getConnection(jdbcUrl);
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, passwordHash);
            ps.setLong(3, System.currentTimeMillis());
            ps.executeUpdate();
        } catch (Exception e) {
            Log.error("§cОшибка сохранения пароля в SQLite: %s", e.getMessage());
        }
    }

    public void deletePassword(UUID uuid) {
        String sql = "DELETE FROM passwords WHERE uuid = ?";
        try (Connection c = DriverManager.getConnection(jdbcUrl);
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.executeUpdate();
        } catch (Exception e) {
            Log.error("§cОшибка удаления пароля из SQLite: %s", e.getMessage());
        }
    }
}
