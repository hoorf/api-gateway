package org.hrf.gateway.core.auth;

import org.hrf.gateway.core.admin.AdminApiException;
import org.hrf.gateway.spi.AppCredential;
import org.hrf.gateway.spi.CredentialStore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.logging.Logger;

/**
 * Default credential store: a configuration baseline plus runtime dynamic
 * records (overrides and tombstones). Reads and writes are protected by the
 * store monitor; mutations persist a complete candidate snapshot before
 * replacing the in-memory state so persistence failures leave memory intact.
 */
public class DynamicCredentialStore implements CredentialStore {

    private static final Logger LOG = Logger.getLogger(DynamicCredentialStore.class.getName());

    private Map<String, AppCredential> configBase = new LinkedHashMap<String, AppCredential>();
    private Map<String, DynamicRecord> dynamicRecords = new LinkedHashMap<String, DynamicRecord>();
    private final CredentialStateStore stateStore;

    public DynamicCredentialStore() {
        this((Map<String, AppCredential>) null, (Map<String, DynamicRecord>) null,
                (CredentialStateStore) null);
    }

    public DynamicCredentialStore(Map<String, AppCredential> configBase) {
        this(configBase, (Map<String, DynamicRecord>) null, (CredentialStateStore) null);
    }

    public DynamicCredentialStore(CredentialStateStore stateStore) {
        this((Map<String, AppCredential>) null, (Map<String, DynamicRecord>) null, stateStore);
    }

    public DynamicCredentialStore(Map<String, AppCredential> configBase, CredentialStateStore stateStore) {
        this(configBase, (Map<String, DynamicRecord>) null, stateStore);
    }

    public DynamicCredentialStore(CredentialStateStore stateStore, Map<String, DynamicRecord> initialRecords) {
        this(null, initialRecords, stateStore);
    }

    public DynamicCredentialStore(Map<String, AppCredential> configBase, CredentialStateStore stateStore,
                                  Map<String, DynamicRecord> initialRecords) {
        this(configBase, initialRecords, stateStore);
    }

    public DynamicCredentialStore(Map<String, AppCredential> configBase,
                                  Map<String, DynamicRecord> initialRecords,
                                  CredentialStateStore stateStore) {
        this.stateStore = stateStore;
        this.configBase = copyConfig(configBase);
        this.dynamicRecords = copyRecords(initialRecords);
    }

    private static Map<String, AppCredential> copyConfig(Map<String, AppCredential> source) {
        Map<String, AppCredential> copy = new LinkedHashMap<String, AppCredential>();
        if (source != null) {
            for (Map.Entry<String, AppCredential> e : source.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    copy.put(e.getKey(), e.getValue());
                }
            }
        }
        return copy;
    }

    private static Map<String, DynamicRecord> copyRecords(Map<String, DynamicRecord> source) {
        Map<String, DynamicRecord> copy = new LinkedHashMap<String, DynamicRecord>();
        if (source != null) {
            for (Map.Entry<String, DynamicRecord> e : source.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    copy.put(e.getKey(), e.getValue());
                }
            }
        }
        return copy;
    }

    @Override
    public synchronized AppCredential get(String appId) {
        if (appId == null) {
            return null;
        }
        DynamicRecord record = dynamicRecords.get(appId);
        if (record != null) {
            if (record.isRevoked()) {
                return null;
            }
            return record.toCredential();
        }
        return configBase.get(appId);
    }

    @Override
    public boolean isWritable() {
        return true;
    }

    @Override
    public synchronized void put(AppCredential credential) {
        if (credential == null || credential.getAppId() == null) {
            return;
        }
        String appId = credential.getAppId();
        Map<String, DynamicRecord> candidate = new LinkedHashMap<String, DynamicRecord>(dynamicRecords);
        DynamicRecord record = new DynamicRecord(appId, credential.getSecret(), credential.isEnabled(),
                new LinkedHashSet<String>(credential.getAllowedApis()), credential.getExpiresAt(),
                false, System.currentTimeMillis());
        candidate.put(appId, record);
        persistCandidate(candidate);
        dynamicRecords = candidate;
    }

    @Override
    public synchronized void revoke(String appId) {
        if (appId == null) {
            return;
        }
        Map<String, DynamicRecord> candidate = new LinkedHashMap<String, DynamicRecord>(dynamicRecords);
        DynamicRecord tombstone = new DynamicRecord(appId, null, false,
                Collections.<String>emptySet(), 0L, true, System.currentTimeMillis());
        candidate.put(appId, tombstone);
        persistCandidate(candidate);
        dynamicRecords = candidate;
    }

    @Override
    public synchronized List<AppCredential> list() {
        List<CredentialEntry> active = entries(false);
        List<AppCredential> result = new ArrayList<AppCredential>(active.size());
        for (CredentialEntry entry : active) {
            if (entry.getCredential() != null) {
                result.add(entry.getCredential());
            }
        }
        return result;
    }

    /** Replaces the configuration baseline while preserving all dynamic records/tombstones. */
    public synchronized void replaceConfig(Map<String, AppCredential> next) {
        this.configBase = copyConfig(next);
    }

    public synchronized List<CredentialEntry> entries(boolean includeRevoked) {
        Set<String> ids = new TreeSet<String>();
        ids.addAll(configBase.keySet());
        ids.addAll(dynamicRecords.keySet());
        List<CredentialEntry> result = new ArrayList<CredentialEntry>();
        for (String appId : ids) {
            DynamicRecord record = dynamicRecords.get(appId);
            if (record != null) {
                if (record.isRevoked()) {
                    if (includeRevoked) {
                        result.add(new CredentialEntry(appId, null, CredentialSource.DYNAMIC,
                                true, record.getUpdatedAt()));
                    }
                } else {
                    result.add(new CredentialEntry(appId, record.toCredential(),
                            CredentialSource.DYNAMIC, false, record.getUpdatedAt()));
                }
            } else {
                AppCredential credential = configBase.get(appId);
                if (credential != null) {
                    result.add(new CredentialEntry(appId, credential, CredentialSource.CONFIG,
                            false, 0L));
                }
            }
        }
        return result;
    }

    public synchronized CredentialEntry entry(String appId) {
        if (appId == null) {
            return null;
        }
        DynamicRecord record = dynamicRecords.get(appId);
        if (record != null) {
            if (record.isRevoked()) {
                return new CredentialEntry(appId, null, CredentialSource.DYNAMIC,
                        true, record.getUpdatedAt());
            }
            return new CredentialEntry(appId, record.toCredential(), CredentialSource.DYNAMIC,
                    false, record.getUpdatedAt());
        }
        AppCredential credential = configBase.get(appId);
        if (credential == null) {
            return null;
        }
        return new CredentialEntry(appId, credential, CredentialSource.CONFIG, false, 0L);
    }

    private void persistCandidate(Map<String, DynamicRecord> candidate) {
        if (stateStore == null) {
            return;
        }
        try {
            stateStore.save(candidate);
        } catch (RuntimeException e) {
            LOG.warning("Failed to persist credential state: " + e.getClass().getSimpleName());
            throw new AdminApiException(500, "STATE_PERSIST_FAILED");
        }
    }
}
