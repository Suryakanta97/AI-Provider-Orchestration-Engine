package com.ai.orchestrator.storage;

import java.sql.*;
import java.time.Instant;
import java.util.*;

public class H2QuotaStore implements QuotaStore {

    private static final String DEFAULT_JDBC_URL =
            "jdbc:h2:mem:ai_orchestrator_quota;DB_CLOSE_DELAY=-1";

    private final String jdbcUrl;
    private final String username;
    private final String password;

    public H2QuotaStore() {
        this(DEFAULT_JDBC_URL, "sa", "");
    }

    public H2QuotaStore(String jdbcUrl, String username, String password) {
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
        initializeSchema();
    }

    private Connection getConnection() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, username, password);
    }

    private void initializeSchema() {
        String sql = """
                CREATE TABLE IF NOT EXISTS ai_account_quota (
                    account_id VARCHAR(128) PRIMARY KEY,
                    provider_id VARCHAR(64) NOT NULL,
                    status VARCHAR(32) NOT NULL,
                    cooldown_until TIMESTAMP WITH TIME ZONE,
                    last_error VARCHAR(1000),
                    request_count BIGINT NOT NULL DEFAULT 0,
                    input_tokens BIGINT NOT NULL DEFAULT 0,
                    output_tokens BIGINT NOT NULL DEFAULT 0,
                    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
                )
                """;
        try (Connection conn = getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to initialize H2 quota schema", e);
        }
    }

    @Override
    public synchronized void registerAccount(String providerId, String accountId, boolean enabled) {
        String initialStatus = enabled ? "ACTIVE" : "DISABLED";
        String mergeSql = """
                MERGE INTO ai_account_quota (account_id, provider_id, status, cooldown_until, last_error, updated_at)
                KEY (account_id)
                VALUES (?, ?, ?, NULL, NULL, CURRENT_TIMESTAMP)
                """;
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(mergeSql)) {
            ps.setString(1, accountId);
            ps.setString(2, providerId);
            ps.setString(3, initialStatus);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to register account in H2: " + accountId, e);
        }
    }

    @Override
    public synchronized boolean isAvailable(String accountId, Instant now) {
        String selectSql = "SELECT status, cooldown_until FROM ai_account_quota WHERE account_id = ?";
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(selectSql)) {
            ps.setString(1, accountId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return false;
                }
                String status = rs.getString("status");
                if ("ACTIVE".equals(status)) {
                    return true;
                }
                if ("RATE_LIMITED".equals(status)) {
                    Timestamp ts = rs.getTimestamp("cooldown_until");
                    if (ts != null && now.isAfter(ts.toInstant())) {
                        clearCooldown(conn, accountId);
                        return true;
                    }
                }
                return false;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to check availability in H2 for " + accountId, e);
        }
    }

    private void clearCooldown(Connection conn, String accountId) throws SQLException {
        String updateSql = """
                UPDATE ai_account_quota
                SET status = 'ACTIVE', cooldown_until = NULL, last_error = NULL, updated_at = CURRENT_TIMESTAMP
                WHERE account_id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(updateSql)) {
            ps.setString(1, accountId);
            ps.executeUpdate();
        }
    }

    @Override
    public synchronized void recordUsage(String providerId, String accountId, int inputTokens, int outputTokens) {
        String sql = """
                UPDATE ai_account_quota
                SET provider_id = ?,
                    request_count = request_count + 1,
                    input_tokens = input_tokens + ?,
                    output_tokens = output_tokens + ?,
                    updated_at = CURRENT_TIMESTAMP
                WHERE account_id = ?
                """;
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, providerId);
            ps.setLong(2, Math.max(0, inputTokens));
            ps.setLong(3, Math.max(0, outputTokens));
            ps.setString(4, accountId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to record usage in H2 for " + accountId, e);
        }
    }

    @Override
    public synchronized void markRateLimited(String accountId, int cooldownSeconds, String reason) {
        Instant until = Instant.now().plusSeconds(Math.max(1, cooldownSeconds));
        String sql = """
                UPDATE ai_account_quota
                SET status = 'RATE_LIMITED', cooldown_until = ?, last_error = ?, updated_at = CURRENT_TIMESTAMP
                WHERE account_id = ?
                """;
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setTimestamp(1, Timestamp.from(until));
            ps.setString(2, truncate(reason));
            ps.setString(3, accountId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to mark rate limited in H2 for " + accountId, e);
        }
    }

    @Override
    public synchronized void markQuotaExhausted(String accountId, String reason) {
        updateStatus(accountId, "QUOTA_EXHAUSTED", reason);
    }

    @Override
    public synchronized void markAuthFailed(String accountId, String reason) {
        updateStatus(accountId, "AUTH_FAILED", reason);
    }

    private void updateStatus(String accountId, String status, String reason) {
        String sql = """
                UPDATE ai_account_quota
                SET status = ?, cooldown_until = NULL, last_error = ?, updated_at = CURRENT_TIMESTAMP
                WHERE account_id = ?
                """;
        try (Connection conn = getConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, status);
            ps.setString(2, truncate(reason));
            ps.setString(3, accountId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to update status in H2 for " + accountId, e);
        }
    }

    @Override
    public synchronized void resetAll() {
        String sql = """
                UPDATE ai_account_quota
                SET status = 'ACTIVE', cooldown_until = NULL, last_error = NULL, updated_at = CURRENT_TIMESTAMP
                WHERE status <> 'DISABLED'
                """;
        try (Connection conn = getConnection(); Statement stmt = conn.createStatement()) {
            stmt.executeUpdate(sql);
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to reset account states in H2", e);
        }
    }

    @Override
    public synchronized List> getHealthSnapshot(Instant now) {
        String sql = "SELECT provider_id, account_id, status, cooldown_until, last_error FROM ai_account_quota ORDER BY account_id";
        List> rows = new ArrayList<>();
        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                String accountId = rs.getString("account_id");
                isAvailable(accountId, now); // expire finished cooldowns if needed
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to refresh cooldowns in H2", e);
        }

        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("provider", rs.getString("provider_id"));
                row.put("accountId", rs.getString("account_id"));
                row.put("status", rs.getString("status"));
                Timestamp ts = rs.getTimestamp("cooldown_until");
                row.put("cooldownUntil", ts != null ? ts.toInstant() : null);
                row.put("lastError", rs.getString("last_error"));
                rows.add(row);
            }
            return rows;
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to read health snapshot from H2", e);
        }
    }

    @Override
    public synchronized List> getUsageSnapshot() {
        String sql = """
                SELECT provider_id, account_id, request_count, input_tokens, output_tokens
                FROM ai_account_quota
                ORDER BY account_id
                """;
        List> rows = new ArrayList<>();
        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                long in = rs.getLong("input_tokens");
                long out = rs.getLong("output_tokens");
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("provider", rs.getString("provider_id"));
                row.put("accountId", rs.getString("account_id"));
                row.put("requests", rs.getLong("request_count"));
                row.put("inputTokens", in);
                row.put("outputTokens", out);
                row.put("totalTokens", in + out);
                rows.add(row);
            }
            return rows;
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to read usage snapshot from H2", e);
        }
    }

    private String truncate(String val) {
        if (val == null) return null;
        return val.length() <= 950 ? val : val.substring(0, 950);
    }
}