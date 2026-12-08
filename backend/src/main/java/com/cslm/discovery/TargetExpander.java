package com.cslm.discovery;

import com.cslm.exception.BadRequestException;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Turns the free-text "hosts" and "ports" of a scan target into the concrete list of
 * endpoints to probe, enforcing the safety limits of {@link DiscoveryProperties}.
 *
 * <p>Hosts: one per line or comma/space separated; each is a hostname, an IPv4/IPv6
 * literal, or an IPv4 CIDR range (e.g. 10.0.0.0/24). Ports: comma/space separated,
 * 1-65535. Anything that would exceed the limits (e.g. 0.0.0.0/0) is rejected with a
 * clear error instead of being silently truncated.
 */
public final class TargetExpander {

    private static final Pattern IPV4 = Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$");
    private static final Pattern HOSTNAME = Pattern.compile(
            "^(?=.{1,253}$)([a-zA-Z0-9_]([a-zA-Z0-9_-]{0,61}[a-zA-Z0-9_])?)(\\.[a-zA-Z0-9_]([a-zA-Z0-9_-]{0,61}[a-zA-Z0-9_])?)*\\.?$");
    private static final Pattern IPV6 = Pattern.compile("^[0-9a-fA-F:]+(%\\w+)?$");

    private TargetExpander() {
    }

    public record Endpoint(String host, int port) {
        @Override
        public String toString() {
            return (host.contains(":") ? "[" + host + "]" : host) + ":" + port;
        }
    }

    public static List<Endpoint> expand(String hosts, String ports, DiscoveryProperties limits) {
        List<String> hostList = expandHosts(hosts, limits.getMaxHostsPerTarget());
        List<Integer> portList = parsePorts(ports, limits.getMaxPortsPerTarget());
        long total = (long) hostList.size() * portList.size();
        if (total > limits.getMaxEndpointsPerRun()) {
            throw new BadRequestException("El objetivo genera " + total + " combinaciones host:puerto y el máximo por "
                    + "escaneo es " + limits.getMaxEndpointsPerRun() + ". Reduzca hosts o puertos.");
        }
        List<Endpoint> endpoints = new ArrayList<>((int) total);
        for (String host : hostList) {
            for (Integer port : portList) {
                endpoints.add(new Endpoint(host, port));
            }
        }
        return endpoints;
    }

    public static List<String> expandHosts(String hosts, int maxHosts) {
        if (hosts == null || hosts.isBlank()) {
            throw new BadRequestException("Debe indicar al menos un host, IP o rango CIDR.");
        }
        Set<String> result = new LinkedHashSet<>();
        for (String raw : hosts.split("[\\s,;]+")) {
            String token = raw.trim();
            if (token.isEmpty()) {
                continue;
            }
            if (token.contains("/")) {
                expandCidr(token, result, maxHosts);
            } else {
                result.add(validateHost(token));
            }
            if (result.size() > maxHosts) {
                throw tooManyHosts(maxHosts);
            }
        }
        if (result.isEmpty()) {
            throw new BadRequestException("Debe indicar al menos un host, IP o rango CIDR.");
        }
        return new ArrayList<>(result);
    }

    public static List<Integer> parsePorts(String ports, int maxPorts) {
        String value = (ports == null || ports.isBlank()) ? "443" : ports;
        Set<Integer> result = new LinkedHashSet<>();
        for (String raw : value.split("[\\s,;]+")) {
            String token = raw.trim();
            if (token.isEmpty()) {
                continue;
            }
            int port;
            try {
                port = Integer.parseInt(token);
            } catch (NumberFormatException e) {
                throw new BadRequestException("Puerto inválido: '" + token + "'.");
            }
            if (port < 1 || port > 65535) {
                throw new BadRequestException("Puerto fuera de rango (1-65535): " + port + ".");
            }
            result.add(port);
        }
        if (result.isEmpty()) {
            throw new BadRequestException("Debe indicar al menos un puerto.");
        }
        if (result.size() > maxPorts) {
            throw new BadRequestException("Máximo " + maxPorts + " puertos por objetivo.");
        }
        return new ArrayList<>(result);
    }

    private static String validateHost(String token) {
        if (IPV4.matcher(token).matches()) {
            parseIpv4(token); // validates each octet
            return token;
        }
        if (token.contains(":") && IPV6.matcher(token).matches()) {
            return token;
        }
        if (HOSTNAME.matcher(token).matches()) {
            return token.toLowerCase(Locale.ROOT);
        }
        throw new BadRequestException("Host inválido: '" + token + "'.");
    }

    private static void expandCidr(String token, Set<String> result, int maxHosts) {
        String[] parts = token.split("/");
        if (parts.length != 2 || !IPV4.matcher(parts[0]).matches()) {
            throw new BadRequestException("Rango CIDR inválido: '" + token + "'. Solo se admiten rangos IPv4 (ej. 10.0.0.0/24).");
        }
        int prefix;
        try {
            prefix = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            throw new BadRequestException("Rango CIDR inválido: '" + token + "'.");
        }
        if (prefix < 0 || prefix > 32) {
            throw new BadRequestException("Rango CIDR inválido: '" + token + "'.");
        }
        long size = 1L << (32 - prefix);
        // /31 and /32 have no network/broadcast address to skip.
        long usable = prefix >= 31 ? size : size - 2;
        if (usable > maxHosts || result.size() + usable > maxHosts) {
            throw tooManyHosts(maxHosts);
        }
        long base = parseIpv4(parts[0]) & (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
        long first = prefix >= 31 ? base : base + 1;
        long last = prefix >= 31 ? base + size - 1 : base + size - 2;
        for (long ip = first; ip <= last; ip++) {
            result.add(formatIpv4(ip));
        }
    }

    private static long parseIpv4(String ip) {
        var m = IPV4.matcher(ip);
        if (!m.matches()) {
            throw new BadRequestException("IP inválida: '" + ip + "'.");
        }
        long value = 0;
        for (int i = 1; i <= 4; i++) {
            int octet = Integer.parseInt(m.group(i));
            if (octet > 255) {
                throw new BadRequestException("IP inválida: '" + ip + "'.");
            }
            value = (value << 8) | octet;
        }
        return value;
    }

    private static String formatIpv4(long ip) {
        return ((ip >> 24) & 0xFF) + "." + ((ip >> 16) & 0xFF) + "." + ((ip >> 8) & 0xFF) + "." + (ip & 0xFF);
    }

    private static BadRequestException tooManyHosts(int maxHosts) {
        return new BadRequestException("El objetivo supera el máximo de " + maxHosts
                + " hosts por objetivo. Divida la red en objetivos más pequeños (ej. rangos /24).");
    }
}
