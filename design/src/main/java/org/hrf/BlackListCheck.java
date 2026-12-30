package org.hrf;

/**
 * Blacklist check contract. Implementations reject blacklisted client IPs or
 * application ids.
 */
public interface BlackListCheck extends BeforeHandler {
}
