package com.cslm.domain;

/**
 * State of a certificate found by a network scan.
 * <ul>
 *   <li>PENDIENTE: new, waiting in the approval queue.</li>
 *   <li>REGISTRADO: added to the inventory by this discovery (automatically or approved).</li>
 *   <li>CONOCIDO: the same serial_number + issuer was already in the inventory.</li>
 *   <li>IGNORADO: dismissed by a person; later scans keep it ignored.</li>
 * </ul>
 */
public enum DiscoveryStatus {
    PENDIENTE,
    REGISTRADO,
    CONOCIDO,
    IGNORADO
}
