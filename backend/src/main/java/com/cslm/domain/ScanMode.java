package com.cslm.domain;

/**
 * What a scan does with a certificate it has never seen before.
 * <ul>
 *   <li>AUTOMATICO: register it straight into the inventory with the target's classification
 *       (requires the target to have an environment; otherwise it falls back to the queue).</li>
 *   <li>REVISION: leave it PENDIENTE in the approval queue.</li>
 * </ul>
 */
public enum ScanMode {
    AUTOMATICO,
    REVISION
}
