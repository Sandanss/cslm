package com.cslm.discovery;

import com.cslm.exception.BadRequestException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TargetExpanderTest {

    private final DiscoveryProperties limits = new DiscoveryProperties();

    @Test
    void expandsHostnamesIpsAndPortsInEveryCombination() {
        List<TargetExpander.Endpoint> endpoints = TargetExpander.expand(
                "api.example.com\n10.0.0.5, Web.Example.com", "443, 8443", limits);

        assertThat(endpoints).extracting(TargetExpander.Endpoint::toString).containsExactly(
                "api.example.com:443", "api.example.com:8443",
                "10.0.0.5:443", "10.0.0.5:8443",
                "web.example.com:443", "web.example.com:8443");
    }

    @Test
    void defaultsToPort443AndRemovesDuplicates() {
        assertThat(TargetExpander.expand("a.example.com a.example.com", " ", limits))
                .extracting(TargetExpander.Endpoint::toString)
                .containsExactly("a.example.com:443");
    }

    @Test
    void cidrSkipsNetworkAndBroadcastAddresses() {
        List<String> hosts = TargetExpander.expandHosts("192.168.1.77/30", 256);
        assertThat(hosts).containsExactly("192.168.1.77", "192.168.1.78");

        assertThat(TargetExpander.expandHosts("10.1.2.0/24", 256)).hasSize(254)
                .startsWith("10.1.2.1").endsWith("10.1.2.254");
        assertThat(TargetExpander.expandHosts("10.1.2.3/32", 256)).containsExactly("10.1.2.3");
    }

    @Test
    void rejectsRangesAboveTheHostLimit() {
        assertThatThrownBy(() -> TargetExpander.expandHosts("0.0.0.0/0", 256))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("máximo de 256 hosts");
        assertThatThrownBy(() -> TargetExpander.expandHosts("10.0.0.0/23", 256))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void rejectsTooManyEndpointsPerRun() {
        DiscoveryProperties tight = new DiscoveryProperties();
        tight.setMaxEndpointsPerRun(10);
        assertThatThrownBy(() -> TargetExpander.expand("10.0.0.0/29", "443,8443", tight))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("12 combinaciones");
    }

    @Test
    void rejectsInvalidInput() {
        assertThatThrownBy(() -> TargetExpander.expandHosts("   ", 256)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> TargetExpander.expandHosts("bad host!", 256)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> TargetExpander.expandHosts("300.1.1.1", 256)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> TargetExpander.expandHosts("10.0.0.0/33", 256)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> TargetExpander.parsePorts("0", 20)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> TargetExpander.parsePorts("https", 20)).isInstanceOf(BadRequestException.class);
    }
}
