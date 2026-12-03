package com.cslm.domain;

/**
 * State machine for {@link AssetRenewal}. Allowed transitions are enforced in
 * {@code AssetRenewalService}, not here - this enum only names the states.
 *
 * <pre>
 * REQUESTED   -&gt; IN_PROGRESS, CANCELLED
 * IN_PROGRESS -&gt; CANCELLED                 (COMPLETED only via the dedicated complete() method)
 * COMPLETED, CANCELLED -&gt; terminal
 * </pre>
 */
public enum RenewalStatus {
    REQUESTED,
    IN_PROGRESS,
    COMPLETED,
    CANCELLED
}
