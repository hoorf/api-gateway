package org.hrf.gateway.core.auth;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Encrypted JSON file backed credential state store. The file contains only
 * AES-GCM ciphertext for secrets ({@code secretEnc}) and is replaced
 * atomically on every save.
 */
public class FileCredentialStateStore implements CredentialStateStore {

    private static final int CURRENT_VERSION = 1;
    private static final Gson PRETTY = new GsonBuilder().disableHtmlEscaping().serializeNulls()
            .setPrettyPrinting().create();

    private final Path path;
    private final String encryptionKey;

    public FileCredentialStateStore(String stateFile, String encryptionKey) {
        this(stateFile == null ? null : Paths.get(stateFile), encryptionKey);
    }

    public FileCredentialStateStore(java.io.File stateFile, String encryptionKey) {
        this(stateFile == null ? null : stateFile.toPath(), encryptionKey);
    }

    public FileCredentialStateStore(Path stateFile, String encryptionKey) {
        if (stateFile == null) {
            throw new IllegalArgumentException("state-file must not be null");
        }
        this.path = stateFile;
        this.encryptionKey = encryptionKey;
    }

    public Path getPath() {
        return path;
    }

    @Override
    public Map<String, DynamicRecord> load() {
        requireEncryptionKey();
        Map<String, DynamicRecord> result = new LinkedHashMap<String, DynamicRecord>();
        if (!Files.exists(path)) {
            return result;
        }
        if (Files.isDirectory(path)) {
            throw new IllegalStateException("credential state file is a directory");
        }
        final String raw;
        try {
            byte[] bytes = Files.readAllBytes(path);
            raw = new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read credential state file", e);
        }
        JsonElement parsed;
        try {
            parsed = new JsonParser().parse(raw);
        } catch (RuntimeException e) {
            throw new IllegalStateException("Malformed credential state file", e);
        }
        if (parsed == null || !parsed.isJsonObject()) {
            throw new IllegalStateException("Malformed credential state file root");
        }
        JsonObject root = parsed.getAsJsonObject();
        JsonElement versionEl = root.get("version");
        if (!isIntegerNumber(versionEl)) {
            throw new IllegalStateException("Missing or invalid credential state file version");
        }
        long version;
        try {
            version = Long.parseLong(((JsonPrimitive) versionEl).getAsNumber().toString());
        } catch (RuntimeException e) {
            throw new IllegalStateException("Invalid credential state file version", e);
        }
        if (version != CURRENT_VERSION) {
            throw new IllegalStateException("Unsupported credential state file version: " + version);
        }
        JsonElement recordsEl = root.get("records");
        if (recordsEl == null || !recordsEl.isJsonArray()) {
            throw new IllegalStateException("Missing credential state records array");
        }
        JsonArray records = recordsEl.getAsJsonArray();
        for (JsonElement element : records) {
            if (element == null || !element.isJsonObject()) {
                throw new IllegalStateException("Malformed credential state record");
            }
            DynamicRecord record = parseRecord(element.getAsJsonObject());
            result.put(record.getAppId(), record);
        }
        return result;
    }

    private DynamicRecord parseRecord(JsonObject obj) {
        String appId = requireNonEmptyString(obj, "appId");
        boolean revoked = optionalBoolean(obj, "revoked", false);
        boolean enabled = optionalBoolean(obj, "enabled", true);
        Set<String> allowedApis = optionalStringSet(obj, "allowedApis");
        long expiresAt = optionalNonNegativeLong(obj, "expiresAt", 0L);
        long updatedAt = optionalLong(obj, "updatedAt", 0L);
        String secret = null;
        JsonElement secretEncEl = obj.get("secretEnc");
        if (!revoked) {
            if (secretEncEl == null || secretEncEl.isJsonNull()
                    || !secretEncEl.isJsonPrimitive() || !((JsonPrimitive) secretEncEl).isString()
                    || ((JsonPrimitive) secretEncEl).getAsString().isEmpty()) {
                throw new IllegalStateException("Missing secretEnc for credential state record");
            }
            try {
                secret = AesGcmCipher.decrypt(((JsonPrimitive) secretEncEl).getAsString(), encryptionKey);
            } catch (RuntimeException e) {
                throw new IllegalStateException("Failed to decrypt credential state record", e);
            }
            if (secret == null || secret.isEmpty()) {
                throw new IllegalStateException("Decrypted credential secret is empty");
            }
        } else if (secretEncEl != null && !secretEncEl.isJsonNull()) {
            if (!secretEncEl.isJsonPrimitive() || !((JsonPrimitive) secretEncEl).isString()) {
                throw new IllegalStateException("Invalid secretEnc for revoked credential state record");
            }
        }
        return new DynamicRecord(appId, secret, enabled, allowedApis, expiresAt, revoked, updatedAt);
    }

    @Override
    public void save(Map<String, DynamicRecord> records) {
        requireEncryptionKey();
        JsonObject root = new JsonObject();
        root.addProperty("version", CURRENT_VERSION);
        JsonArray array = new JsonArray();
        if (records != null) {
            for (DynamicRecord record : records.values()) {
                if (record == null) {
                    continue;
                }
                JsonObject item = new JsonObject();
                item.addProperty("appId", record.getAppId());
                String secret = record.getSecret();
                if (!record.isRevoked() && secret != null && !secret.isEmpty()) {
                    item.addProperty("secretEnc", AesGcmCipher.encrypt(secret, encryptionKey));
                } else {
                    item.add("secretEnc", JsonNull.INSTANCE);
                }
                item.addProperty("enabled", record.isEnabled());
                JsonArray allowed = new JsonArray();
                if (record.getAllowedApis() != null) {
                    for (String api : record.getAllowedApis()) {
                        if (api != null) {
                            allowed.add(new JsonPrimitive(api));
                        }
                    }
                }
                item.add("allowedApis", allowed);
                item.addProperty("expiresAt", record.getExpiresAt());
                item.addProperty("revoked", record.isRevoked());
                item.addProperty("updatedAt", record.getUpdatedAt());
                array.add(item);
            }
        }
        root.add("records", array);
        final byte[] bytes = PRETTY.toJson(root).getBytes(StandardCharsets.UTF_8);

        Path absolute = path.toAbsolutePath();
        Path parent = absolute.getParent();
        Path tmp = null;
        try {
            if (parent != null) {
                Files.createDirectories(parent);
            }
            String prefix = absolute.getFileName().toString();
            while (prefix.length() < 3) {
                prefix = prefix + "_";
            }
            tmp = Files.createTempFile(parent, prefix, ".tmp");
            try {
                Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException ignored) {
                // Windows/default ACLs are used as-is.
            } catch (IOException ignored) {
                // Best-effort permission tightening only.
            }
            Files.write(tmp, bytes);
            try {
                Files.move(tmp, absolute, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, absolute, StandardCopyOption.REPLACE_EXISTING);
            }
            tmp = null;
        } catch (IOException e) {
            throw new IllegalStateException("Failed to persist credential state file", e);
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException ignored) {
                }
            }
        }
    }

    private void requireEncryptionKey() {
        if (encryptionKey == null || encryptionKey.trim().isEmpty()) {
            throw new IllegalStateException("gateway.auth.encryption-key is required when gateway.auth.state-file is configured");
        }
    }

    private static String requireNonEmptyString(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive() || !((JsonPrimitive) el).isString()) {
            throw new IllegalStateException("Invalid credential state field: " + field);
        }
        String value = ((JsonPrimitive) el).getAsString();
        if (value.trim().isEmpty()) {
            throw new IllegalStateException("Empty credential state field: " + field);
        }
        return value;
    }

    private static boolean optionalBoolean(JsonObject obj, String field, boolean defaultValue) {
        JsonElement el = obj.get(field);
        if (el == null || el.isJsonNull()) {
            return defaultValue;
        }
        if (!el.isJsonPrimitive() || !((JsonPrimitive) el).isBoolean()) {
            throw new IllegalStateException("Invalid credential state field: " + field);
        }
        return ((JsonPrimitive) el).getAsBoolean();
    }

    private static Set<String> optionalStringSet(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        if (el == null || el.isJsonNull()) {
            return new LinkedHashSet<String>();
        }
        if (!el.isJsonArray()) {
            throw new IllegalStateException("Invalid credential state field: " + field);
        }
        Set<String> result = new LinkedHashSet<String>();
        for (JsonElement item : el.getAsJsonArray()) {
            if (item == null || item.isJsonNull() || !item.isJsonPrimitive()
                    || !((JsonPrimitive) item).isString()) {
                throw new IllegalStateException("Invalid credential state field: " + field);
            }
            String value = ((JsonPrimitive) item).getAsString();
            if (!value.trim().isEmpty()) {
                result.add(value);
            }
        }
        return result;
    }

    private static long optionalLong(JsonObject obj, String field, long defaultValue) {
        JsonElement el = obj.get(field);
        if (el == null || el.isJsonNull()) {
            return defaultValue;
        }
        if (!isIntegerNumber(el)) {
            throw new IllegalStateException("Invalid credential state field: " + field);
        }
        try {
            return Long.parseLong(((JsonPrimitive) el).getAsNumber().toString());
        } catch (RuntimeException e) {
            throw new IllegalStateException("Invalid credential state field: " + field, e);
        }
    }

    private static long optionalNonNegativeLong(JsonObject obj, String field, long defaultValue) {
        long value = optionalLong(obj, field, defaultValue);
        if (value < 0L) {
            throw new IllegalStateException("Invalid credential state field: " + field);
        }
        return value;
    }

    private static boolean isIntegerNumber(JsonElement el) {
        if (el == null || !el.isJsonPrimitive()) {
            return false;
        }
        JsonPrimitive primitive = (JsonPrimitive) el;
        if (!primitive.isNumber()) {
            return false;
        }
        String raw = primitive.getAsNumber().toString();
        if (raw.isEmpty()) {
            return false;
        }
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }
}
