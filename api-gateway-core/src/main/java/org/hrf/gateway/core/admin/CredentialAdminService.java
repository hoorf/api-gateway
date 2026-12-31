package org.hrf.gateway.core.admin;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.hrf.gateway.core.auth.CachingCredentialStore;
import org.hrf.gateway.core.auth.CredentialEntry;
import org.hrf.gateway.core.auth.CredentialSource;
import org.hrf.gateway.core.auth.DynamicCredentialStore;
import org.hrf.gateway.spi.AppCredential;
import org.hrf.gateway.spi.CredentialStore;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.logging.Logger;

/**
 * Credential administration business logic: strict validation, runtime
 * mutations, cache invalidation, audit logging and persistence rollback via
 * the underlying {@link CredentialStore}.
 */
public class CredentialAdminService {

    private static final Logger LOG = Logger.getLogger(CredentialAdminService.class.getName());
    private static final Pattern APP_ID_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final String ACTION_CREATE = "CREATE";
    private static final String ACTION_UPDATE = "UPDATE";
    private static final String ACTION_ROTATE = "ROTATE";
    private static final String ACTION_REVOKE = "REVOKE";
    private static final Set<String> CREATE_FIELDS = new HashSet<String>(
            Arrays.asList("appId", "secret", "enabled", "allowedApis", "expiresAt"));
    private static final Set<String> UPDATE_FIELDS = new HashSet<String>(
            Arrays.asList("enabled", "allowedApis", "expiresAt"));
    private static final Set<String> ROTATE_FIELDS = Collections.singleton("secret");

    private final CredentialStore store;
    private final CachingCredentialStore cache;
    private final AdminAuditSink auditSink;
    private final int secretMinLength;

    public CredentialAdminService(CredentialStore credentialStore) {
        this(credentialStore, null, new JulAdminAuditSink(), 16);
    }

    public CredentialAdminService(CredentialStore credentialStore, CachingCredentialStore credentialCache) {
        this(credentialStore, credentialCache, new JulAdminAuditSink(), 16);
    }

    public CredentialAdminService(CredentialStore credentialStore, AdminAuditSink auditSink) {
        this(credentialStore, null, auditSink, 16);
    }

    public CredentialAdminService(CredentialStore credentialStore, AdminAuditSink auditSink, int secretMinLength) {
        this(credentialStore, null, auditSink, secretMinLength);
    }

    public CredentialAdminService(CredentialStore credentialStore, CachingCredentialStore credentialCache,
                                  AdminAuditSink auditSink) {
        this(credentialStore, credentialCache, auditSink, 16);
    }

    public CredentialAdminService(CredentialStore credentialStore, CachingCredentialStore credentialCache,
                                  AdminAuditSink auditSink, int secretMinLength) {
        if (credentialStore == null) {
            throw new IllegalArgumentException("credentialStore must not be null");
        }
        CredentialStore actualStore = credentialStore;
        CachingCredentialStore actualCache = credentialCache;
        if (credentialStore instanceof CachingCredentialStore) {
            CachingCredentialStore wrapper = (CachingCredentialStore) credentialStore;
            actualStore = wrapper.getDelegate();
            if (actualCache == null) {
                actualCache = wrapper;
            }
        }
        this.store = actualStore;
        this.cache = actualCache;
        this.auditSink = auditSink == null ? new JulAdminAuditSink() : auditSink;
        this.secretMinLength = secretMinLength;
    }

    public List<CredentialView> list(boolean includeRevoked) {
        List<CredentialEntry> entries = new ArrayList<CredentialEntry>();
        if (store instanceof DynamicCredentialStore) {
            entries.addAll(((DynamicCredentialStore) store).entries(includeRevoked));
        } else {
            List<AppCredential> credentials = store.list();
            if (credentials != null) {
                for (AppCredential credential : credentials) {
                    if (credential != null) {
                        entries.add(new CredentialEntry(credential.getAppId(), credential,
                                CredentialSource.EXTERNAL, false, 0L));
                    }
                }
            }
            Collections.sort(entries, new Comparator<CredentialEntry>() {
                @Override
                public int compare(CredentialEntry a, CredentialEntry b) {
                    String left = a.getAppId() == null ? "" : a.getAppId();
                    String right = b.getAppId() == null ? "" : b.getAppId();
                    return left.compareTo(right);
                }
            });
        }
        List<CredentialView> result = new ArrayList<CredentialView>(entries.size());
        for (CredentialEntry entry : entries) {
            result.add(toView(entry));
        }
        return result;
    }

    public List<CredentialView> list() {
        return list(false);
    }

    public CredentialView detail(String appId) {
        validateAppId(appId);
        if (store instanceof DynamicCredentialStore) {
            CredentialEntry entry = ((DynamicCredentialStore) store).entry(appId);
            if (entry == null) {
                throw new AdminApiException(404, "credential not found: " + appId);
            }
            return toView(entry);
        }
        AppCredential credential = store.get(appId);
        if (credential == null) {
            throw new AdminApiException(404, "credential not found: " + appId);
        }
        return toView(new CredentialEntry(appId, credential, CredentialSource.EXTERNAL, false, 0L));
    }

    public Map<String, Object> create(JsonObject body) {
        return create(body, null);
    }

    public Map<String, Object> create(String appId, String secret, Boolean enabled,
                                      Collection<String> allowedApis, Long expiresAt) {
        return create(appId, secret, enabled, allowedApis, expiresAt, null);
    }

    public Map<String, Object> create(String appId, String secret, Boolean enabled,
                                      Collection<String> allowedApis, Long expiresAt, String remoteIp) {
        JsonObject body = new JsonObject();
        if (appId != null) {
            body.addProperty("appId", appId);
        }
        if (secret != null) {
            body.addProperty("secret", secret);
        }
        if (enabled != null) {
            body.addProperty("enabled", enabled);
        }
        if (allowedApis != null) {
            JsonArray array = new JsonArray();
            for (String api : allowedApis) {
                if (api == null) {
                    array.add(com.google.gson.JsonNull.INSTANCE);
                } else {
                    array.add(new JsonPrimitive(api));
                }
            }
            body.add("allowedApis", array);
        }
        if (expiresAt != null) {
            body.addProperty("expiresAt", expiresAt);
        }
        return create(body, remoteIp);
    }

    public Map<String, Object> create(JsonObject body, String remoteIp) {
        AuditContext audit = new AuditContext(ACTION_CREATE, remoteIp, initialSource());
        audit.changedFields = "appId,secret,enabled,allowedApis,expiresAt";
        try {
            CreateInput input = parseCreate(body);
            audit.appId = input.appId;
            audit.enabled = input.enabled;
            audit.allowedApiCount = input.allowedApis.size();
            audit.expiresAt = input.expiresAt;
            SecretResult result = performCreate(input);
            audit.applyView(result.view);
            audit.changedFields = "appId,secret,enabled,allowedApis,expiresAt";
            auditSuccess(audit);
            return toDataMap(result.view, result.secret);
        } catch (AdminApiException e) {
            enrichAuditFromBody(audit, body);
            auditFailure(audit, e);
            throw e;
        } catch (RuntimeException e) {
            enrichAuditFromBody(audit, body);
            AdminApiException wrapped = wrapUnexpected(e);
            auditFailure(audit, wrapped);
            throw wrapped;
        }
    }

    public CredentialView update(String appId, JsonObject body) {
        return update(appId, body, null);
    }

    public CredentialView update(String appId, Boolean enabled, Collection<String> allowedApis, Long expiresAt) {
        return update(appId, enabled, allowedApis, expiresAt, null);
    }

    public CredentialView update(String appId, Boolean enabled, Collection<String> allowedApis, Long expiresAt,
                                 String remoteIp) {
        JsonObject body = new JsonObject();
        if (enabled != null) {
            body.addProperty("enabled", enabled);
        }
        if (allowedApis != null) {
            JsonArray array = new JsonArray();
            for (String api : allowedApis) {
                if (api == null) {
                    array.add(com.google.gson.JsonNull.INSTANCE);
                } else {
                    array.add(new JsonPrimitive(api));
                }
            }
            body.add("allowedApis", array);
        }
        if (expiresAt != null) {
            body.addProperty("expiresAt", expiresAt);
        }
        return update(appId, body, remoteIp);
    }

    public CredentialView update(String appId, JsonObject body, String remoteIp) {
        AuditContext audit = new AuditContext(ACTION_UPDATE, remoteIp, initialSource());
        audit.appId = appId;
        try {
            validateAppId(appId);
            UpdateInput input = parseUpdate(body);
            audit.changedFields = input.changedFields;
            if (input.hasEnabled) {
                audit.enabled = input.enabled;
            }
            if (input.hasAllowedApis) {
                audit.allowedApiCount = input.allowedApis.size();
            }
            if (input.hasExpiresAt) {
                audit.expiresAt = input.expiresAt;
            }
            CredentialView view = performUpdate(appId, input);
            audit.applyView(view);
            audit.changedFields = input.changedFields;
            auditSuccess(audit);
            return view;
        } catch (AdminApiException e) {
            enrichAuditFromBody(audit, body);
            auditFailure(audit, e);
            throw e;
        } catch (RuntimeException e) {
            enrichAuditFromBody(audit, body);
            AdminApiException wrapped = wrapUnexpected(e);
            auditFailure(audit, wrapped);
            throw wrapped;
        }
    }

    public Map<String, Object> rotate(String appId) {
        return rotate(appId, null, null);
    }

    public Map<String, Object> rotate(String appId, JsonObject body) {
        return rotate(appId, body, null);
    }

    public Map<String, Object> rotate(String appId, JsonObject body, String remoteIp) {
        AuditContext audit = new AuditContext(ACTION_ROTATE, remoteIp, initialSource());
        audit.appId = appId;
        audit.changedFields = "secret";
        try {
            validateAppId(appId);
            String explicitSecret = parseRotate(body);
            SecretResult result = performRotate(appId, explicitSecret);
            audit.applyView(result.view);
            audit.changedFields = "secret";
            auditSuccess(audit);
            return toDataMap(result.view, result.secret);
        } catch (AdminApiException e) {
            auditFailure(audit, e);
            throw e;
        } catch (RuntimeException e) {
            AdminApiException wrapped = wrapUnexpected(e);
            auditFailure(audit, wrapped);
            throw wrapped;
        }
    }

    public CredentialView revoke(String appId) {
        return revoke(appId, null);
    }

    public CredentialView revoke(String appId, String remoteIp) {
        AuditContext audit = new AuditContext(ACTION_REVOKE, remoteIp, initialSource());
        audit.appId = appId;
        audit.changedFields = "revoked";
        try {
            validateAppId(appId);
            CredentialView view = performRevoke(appId);
            audit.applyView(view);
            audit.changedFields = "revoked";
            auditSuccess(audit);
            return view;
        } catch (AdminApiException e) {
            auditFailure(audit, e);
            throw e;
        } catch (RuntimeException e) {
            AdminApiException wrapped = wrapUnexpected(e);
            auditFailure(audit, wrapped);
            throw wrapped;
        }
    }

    /** Records a FAILURE audit event for request-level rejection before service dispatch. */
    public void auditRejected(String action, String appId, String remoteIp, String error) {
        try {
            AuditContext audit = new AuditContext(action, remoteIp, initialSource());
            audit.appId = appId;
            audit.changedFields = defaultChangedFields(action);
            AdminApiException failure = new AdminApiException(400, error == null ? "request failed" : error);
            auditFailure(audit, failure);
        } catch (RuntimeException ignored) {
        }
    }

    private SecretResult performCreate(CreateInput input) {
        ensureWritable();
        synchronized (store) {
            if (existsActive(input.appId)) {
                throw new AdminApiException(409, "credential already exists: " + input.appId);
            }
            String secret = input.secret == null ? generateSecret() : input.secret;
            AppCredential credential = new AppCredential(input.appId, secret, input.enabled,
                    input.allowedApis, input.expiresAt);
            writeCredential(credential);
            invalidateCache(input.appId);
            CredentialView view = viewAfterWrite(input.appId, credential);
            return new SecretResult(view, secret);
        }
    }

    private CredentialView performUpdate(String appId, UpdateInput input) {
        ensureWritable();
        synchronized (store) {
            AppCredential current = currentActiveOrThrow(appId);
            boolean enabled = input.hasEnabled ? input.enabled : current.isEnabled();
            Set<String> allowedApis = input.hasAllowedApis
                    ? input.allowedApis : new LinkedHashSet<String>(current.getAllowedApis());
            long expiresAt = input.hasExpiresAt ? input.expiresAt : current.getExpiresAt();
            AppCredential updated = new AppCredential(appId, current.getSecret(), enabled, allowedApis, expiresAt);
            writeCredential(updated);
            invalidateCache(appId);
            return viewAfterWrite(appId, updated);
        }
    }

    private SecretResult performRotate(String appId, String explicitSecret) {
        ensureWritable();
        synchronized (store) {
            AppCredential current = currentActiveOrThrow(appId);
            String newSecret = explicitSecret == null ? generateSecret() : explicitSecret;
            AppCredential rotated = new AppCredential(appId, newSecret, current.isEnabled(),
                    current.getAllowedApis(), current.getExpiresAt());
            writeCredential(rotated);
            invalidateCache(appId);
            CredentialView view = viewAfterWrite(appId, rotated);
            return new SecretResult(view, newSecret);
        }
    }

    private CredentialView performRevoke(String appId) {
        ensureWritable();
        synchronized (store) {
            if (store instanceof DynamicCredentialStore) {
                DynamicCredentialStore dynamic = (DynamicCredentialStore) store;
                CredentialEntry entry = dynamic.entry(appId);
                if (entry == null) {
                    throw new AdminApiException(404, "credential not found: " + appId);
                }
                if (entry.isRevoked()) {
                    invalidateCache(appId);
                    return toView(entry);
                }
                dynamic.revoke(appId);
                invalidateCache(appId);
                CredentialEntry after = dynamic.entry(appId);
                if (after == null) {
                    return toView(new CredentialEntry(appId, null, CredentialSource.DYNAMIC,
                            true, System.currentTimeMillis()));
                }
                return toView(after);
            }
            AppCredential current = store.get(appId);
            if (current == null) {
                throw new AdminApiException(404, "credential not found: " + appId);
            }
            store.revoke(appId);
            invalidateCache(appId);
            return toView(new CredentialEntry(appId, null, CredentialSource.EXTERNAL,
                    true, System.currentTimeMillis()));
        }
    }

    private boolean existsActive(String appId) {
        if (store instanceof DynamicCredentialStore) {
            CredentialEntry entry = ((DynamicCredentialStore) store).entry(appId);
            return entry != null && !entry.isRevoked();
        }
        return store.get(appId) != null;
    }

    private AppCredential currentActiveOrThrow(String appId) {
        if (store instanceof DynamicCredentialStore) {
            CredentialEntry entry = ((DynamicCredentialStore) store).entry(appId);
            if (entry == null) {
                throw new AdminApiException(404, "credential not found: " + appId);
            }
            if (entry.isRevoked()) {
                throw new AdminApiException(404, "credential is revoked: " + appId);
            }
            AppCredential credential = entry.getCredential();
            if (credential == null) {
                throw new AdminApiException(404, "credential not found: " + appId);
            }
            return credential;
        }
        AppCredential credential = store.get(appId);
        if (credential == null) {
            throw new AdminApiException(404, "credential not found: " + appId);
        }
        return credential;
    }

    private void ensureWritable() {
        if (store == null || !store.isWritable()) {
            throw new AdminApiException(501, "credential store is read-only");
        }
    }

    private void writeCredential(AppCredential credential) {
        try {
            store.put(credential);
        } catch (UnsupportedOperationException e) {
            throw new AdminApiException(501, "credential store is read-only");
        }
    }

    private CredentialView viewAfterWrite(String appId, AppCredential written) {
        if (store instanceof DynamicCredentialStore) {
            CredentialEntry entry = ((DynamicCredentialStore) store).entry(appId);
            if (entry != null) {
                return toView(entry);
            }
            return toView(new CredentialEntry(appId, written, CredentialSource.DYNAMIC,
                    false, System.currentTimeMillis()));
        }
        return toView(new CredentialEntry(appId, written, CredentialSource.EXTERNAL, false, 0L));
    }

    private void invalidateCache(String appId) {
        if (cache != null) {
            cache.invalidate(appId);
        } else if (store instanceof CachingCredentialStore) {
            ((CachingCredentialStore) store).invalidate(appId);
        }
    }

    private CredentialView toView(CredentialEntry entry) {
        CredentialView view = new CredentialView();
        view.setAppId(entry.getAppId());
        view.setSource(entry.getSource() == null ? initialSource() : entry.getSource().name());
        view.setUpdatedAt(entry.getUpdatedAt());
        if (entry.isRevoked() || entry.getCredential() == null) {
            view.setEnabled(false);
            view.setAllowedApis(Collections.<String>emptyList());
            view.setExpiresAt(0L);
            view.setStatus(entry.isRevoked() ? "REVOKED" : entry.getStatus().name());
            view.setHasSecret(false);
            return view;
        }
        AppCredential credential = entry.getCredential();
        if (credential.getAppId() != null) {
            view.setAppId(credential.getAppId());
        }
        view.setEnabled(credential.isEnabled());
        view.setAllowedApis(new ArrayList<String>(credential.getAllowedApis()));
        view.setExpiresAt(credential.getExpiresAt());
        view.setStatus(entry.getStatus().name());
        view.setHasSecret(credential.getSecret() != null && !credential.getSecret().isEmpty());
        return view;
    }

    private Map<String, Object> toDataMap(CredentialView view, String secret) {
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("appId", view.getAppId());
        data.put("enabled", view.isEnabled());
        data.put("allowedApis", view.getAllowedApis());
        data.put("expiresAt", view.getExpiresAt());
        data.put("source", view.getSource());
        data.put("status", view.getStatus());
        data.put("updatedAt", view.getUpdatedAt());
        data.put("hasSecret", view.isHasSecret());
        data.put("secret", secret);
        return data;
    }

    private CreateInput parseCreate(JsonObject body) {
        if (body == null) {
            throw new AdminApiException(400, "request body must be a JSON object");
        }
        rejectUnknownFields(body, CREATE_FIELDS);
        JsonElement appIdEl = body.get("appId");
        if (!isString(appIdEl)) {
            throw new AdminApiException(400, "appId is required and must be a string");
        }
        String appId = ((JsonPrimitive) appIdEl).getAsString();
        validateAppId(appId);
        CreateInput input = new CreateInput();
        input.appId = appId;
        JsonElement secretEl = body.get("secret");
        if (secretEl == null || secretEl.isJsonNull()) {
            input.secret = null;
        } else {
            input.secret = parseSecret(secretEl);
        }
        input.enabled = parseOptionalBoolean(body.get("enabled"), "enabled", true);
        JsonElement allowedEl = body.get("allowedApis");
        input.allowedApis = allowedEl == null ? new LinkedHashSet<String>() : parseAllowedApis(allowedEl);
        JsonElement expiresEl = body.get("expiresAt");
        input.expiresAt = expiresEl == null ? 0L : parseExpiresAt(expiresEl);
        return input;
    }

    private UpdateInput parseUpdate(JsonObject body) {
        if (body == null) {
            throw new AdminApiException(400, "request body must be a JSON object");
        }
        rejectUnknownFields(body, UPDATE_FIELDS);
        UpdateInput input = new UpdateInput();
        List<String> changed = new ArrayList<String>();
        if (body.has("enabled")) {
            input.hasEnabled = true;
            input.enabled = parseOptionalBoolean(body.get("enabled"), "enabled", false);
            changed.add("enabled");
        }
        if (body.has("allowedApis")) {
            input.hasAllowedApis = true;
            input.allowedApis = parseAllowedApis(body.get("allowedApis"));
            changed.add("allowedApis");
        }
        if (body.has("expiresAt")) {
            input.hasExpiresAt = true;
            input.expiresAt = parseExpiresAt(body.get("expiresAt"));
            changed.add("expiresAt");
        }
        if (changed.isEmpty()) {
            throw new AdminApiException(400, "at least one updatable field is required");
        }
        input.changedFields = join(changed);
        return input;
    }

    private String parseRotate(JsonObject body) {
        if (body == null) {
            return null;
        }
        rejectUnknownFields(body, ROTATE_FIELDS);
        if (!body.has("secret")) {
            return null;
        }
        JsonElement secretEl = body.get("secret");
        if (secretEl == null || secretEl.isJsonNull()) {
            throw new AdminApiException(400, "secret must be a string");
        }
        return parseSecret(secretEl);
    }

    private void rejectUnknownFields(JsonObject body, Set<String> allowed) {
        for (Map.Entry<String, JsonElement> entry : body.entrySet()) {
            if (!allowed.contains(entry.getKey())) {
                throw new AdminApiException(400, "unknown field: " + entry.getKey());
            }
        }
    }

    private String parseSecret(JsonElement element) {
        if (!isString(element)) {
            throw new AdminApiException(400, "secret must be a string");
        }
        String secret = ((JsonPrimitive) element).getAsString();
        if (secret.length() < secretMinLength) {
            throw new AdminApiException(400, "secret is too short; minimum length is " + secretMinLength);
        }
        if (secret.length() > 256) {
            throw new AdminApiException(400, "secret is too long; maximum length is 256");
        }
        return secret;
    }

    private boolean parseOptionalBoolean(JsonElement element, String field, boolean defaultValue) {
        if (element == null) {
            return defaultValue;
        }
        if (element.isJsonNull() || !element.isJsonPrimitive() || !((JsonPrimitive) element).isBoolean()) {
            throw new AdminApiException(400, field + " must be a boolean");
        }
        return ((JsonPrimitive) element).getAsBoolean();
    }

    private Set<String> parseAllowedApis(JsonElement element) {
        if (element == null || element.isJsonNull() || !element.isJsonArray()) {
            throw new AdminApiException(400, "allowedApis must be an array of strings");
        }
        Set<String> result = new LinkedHashSet<String>();
        JsonArray array = element.getAsJsonArray();
        for (JsonElement item : array) {
            if (!isString(item)) {
                throw new AdminApiException(400, "allowedApis must be an array of strings");
            }
            String value = ((JsonPrimitive) item).getAsString();
            if (value.trim().isEmpty()) {
                throw new AdminApiException(400, "allowedApis elements must be non-empty strings");
            }
            result.add(value);
        }
        return result;
    }

    private long parseExpiresAt(JsonElement element) {
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()
                || !((JsonPrimitive) element).isNumber()) {
            throw new AdminApiException(400, "expiresAt must be a non-negative integer epoch millis");
        }
        String raw = ((JsonPrimitive) element).getAsNumber().toString();
        if (!isDigits(raw)) {
            throw new AdminApiException(400, "expiresAt must be a non-negative integer epoch millis");
        }
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException e) {
            throw new AdminApiException(400, "expiresAt must be a non-negative integer epoch millis");
        }
    }

    private static boolean isDigits(String raw) {
        if (raw == null || raw.isEmpty()) {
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

    private static boolean isString(JsonElement element) {
        return element != null && !element.isJsonNull() && element.isJsonPrimitive()
                && ((JsonPrimitive) element).isString();
    }

    private void validateAppId(String appId) {
        if (appId == null || !APP_ID_PATTERN.matcher(appId).matches()) {
            throw new AdminApiException(400, "invalid appId");
        }
    }

    private String generateSecret() {
        byte[] random = new byte[32];
        SECURE_RANDOM.nextBytes(random);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(random);
    }

    private String initialSource() {
        return store instanceof DynamicCredentialStore
                ? CredentialSource.DYNAMIC.name() : CredentialSource.EXTERNAL.name();
    }

    private static String join(List<String> values) {
        StringBuilder sb = new StringBuilder();
        for (String value : values) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(value);
        }
        return sb.toString();
    }

    private static String defaultChangedFields(String action) {
        if (ACTION_CREATE.equals(action)) {
            return "appId,secret,enabled,allowedApis,expiresAt";
        }
        if (ACTION_ROTATE.equals(action)) {
            return "secret";
        }
        if (ACTION_REVOKE.equals(action)) {
            return "revoked";
        }
        return "";
    }

    private void enrichAuditFromBody(AuditContext audit, JsonObject body) {
        if (body == null) {
            return;
        }
        if (audit.appId == null) {
            JsonElement appIdEl = body.get("appId");
            if (isString(appIdEl)) {
                audit.appId = ((JsonPrimitive) appIdEl).getAsString();
            }
        }
        JsonElement enabledEl = body.get("enabled");
        if (enabledEl != null && enabledEl.isJsonPrimitive() && ((JsonPrimitive) enabledEl).isBoolean()) {
            audit.enabled = ((JsonPrimitive) enabledEl).getAsBoolean();
        }
        JsonElement allowedEl = body.get("allowedApis");
        if (allowedEl != null && allowedEl.isJsonArray()) {
            audit.allowedApiCount = allowedEl.getAsJsonArray().size();
        }
        JsonElement expiresEl = body.get("expiresAt");
        if (expiresEl != null && expiresEl.isJsonPrimitive() && ((JsonPrimitive) expiresEl).isNumber()) {
            String raw = ((JsonPrimitive) expiresEl).getAsNumber().toString();
            if (isDigits(raw)) {
                try {
                    audit.expiresAt = Long.parseLong(raw);
                } catch (NumberFormatException ignored) {
                }
            }
        }
    }

    private AdminApiException wrapUnexpected(RuntimeException e) {
        LOG.warning("Unexpected credential admin error: " + e.getClass().getSimpleName());
        return new AdminApiException(500, "internal error");
    }

    private void auditSuccess(AuditContext context) {
        recordSafely(new AdminAuditEvent(System.currentTimeMillis(), context.action, context.appId,
                context.remoteIp, "SUCCESS", null, context.changedFields, context.enabled,
                context.allowedApiCount, context.expiresAt, context.source));
    }

    private void auditFailure(AuditContext context, AdminApiException failure) {
        recordSafely(new AdminAuditEvent(System.currentTimeMillis(), context.action, context.appId,
                context.remoteIp, "FAILURE", failure.getMessage(), context.changedFields,
                context.enabled, context.allowedApiCount, context.expiresAt, context.source));
    }

    private void recordSafely(AdminAuditEvent event) {
        try {
            auditSink.record(event);
        } catch (Throwable t) {
            LOG.warning("Failed to record credential audit event: " + t.getClass().getSimpleName());
        }
    }

    private static final class CreateInput {
        String appId;
        String secret;
        boolean enabled = true;
        Set<String> allowedApis = Collections.emptySet();
        long expiresAt;
    }

    private static final class UpdateInput {
        boolean hasEnabled;
        boolean enabled;
        boolean hasAllowedApis;
        Set<String> allowedApis = Collections.emptySet();
        boolean hasExpiresAt;
        long expiresAt;
        String changedFields;
    }

    private static final class SecretResult {
        final CredentialView view;
        final String secret;

        SecretResult(CredentialView view, String secret) {
            this.view = view;
            this.secret = secret;
        }
    }

    private static final class AuditContext {
        final String action;
        final String remoteIp;
        String appId;
        String changedFields;
        String source;
        boolean enabled;
        int allowedApiCount;
        long expiresAt;

        AuditContext(String action, String remoteIp, String source) {
            this.action = action;
            this.remoteIp = remoteIp;
            this.source = source;
        }

        void applyView(CredentialView view) {
            this.appId = view.getAppId();
            this.enabled = view.isEnabled();
            this.allowedApiCount = view.getAllowedApis() == null ? 0 : view.getAllowedApis().size();
            this.expiresAt = view.getExpiresAt();
            this.source = view.getSource();
        }
    }
}
