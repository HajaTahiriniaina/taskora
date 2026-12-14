package com.taskora.notification.adapter.out.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import org.apache.hc.client5.http.DnsResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-NOTIF-014 — adresses publiques seulement (N-ADR-5 point 3). */
class PublicAddressDnsResolverTest {
  private static final String HOST = "fcm.googleapis.com";

  private static InetAddress ip(String literal) {
    try {
      return InetAddress.getByName(literal);
    } catch (UnknownHostException e) {
      throw new IllegalArgumentException(e);
    }
  }

  private static PublicAddressDnsResolver resolving(String... literals) {
    InetAddress[] addresses =
        Arrays.stream(literals).map(PublicAddressDnsResolverTest::ip).toArray(InetAddress[]::new);
    return new PublicAddressDnsResolver(
        new DnsResolver() {
          @Override
          public InetAddress[] resolve(String host) {
            return addresses.clone();
          }

          @Override
          public String resolveCanonicalHostname(String host) {
            return host;
          }
        });
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "0.0.0.0",
        "0.255.255.255",
        "10.0.0.1",
        "10.255.255.255",
        "100.64.0.1",
        "100.127.255.255",
        "127.0.0.1",
        "127.255.255.254",
        "169.254.169.254",
        "172.16.0.1",
        "172.31.255.255",
        "192.0.0.1",
        "192.0.2.1",
        "192.168.1.1",
        "198.18.0.1",
        "198.19.255.255",
        "198.51.100.1",
        "203.0.113.1",
        "224.0.0.1",
        "239.255.255.255",
        "240.0.0.1",
        "255.255.255.255",
        "::",
        "::1",
        "fc00::1",
        "fd12:3456::1",
        "fe80::1",
        "ff02::1",
        "2001:db8::1",
        "::ffff:10.0.0.1",
        "::ffff:127.0.0.1",
        "64:ff9b::a00:1",
        "64:ff9b::7f00:1"
      })
  @DisplayName("SC-NOTIF-014 adresse non publique refusée, sans l'écrire dans le message")
  void blocked(String address) {
    assertThatThrownBy(() -> resolving(address).resolve(HOST))
        .isInstanceOf(PublicAddressDnsResolver.BlockedAddressException.class)
        .hasMessageNotContaining(address);
    assertThatThrownBy(() -> resolving(address).resolve(HOST, 443))
        .isInstanceOf(PublicAddressDnsResolver.BlockedAddressException.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "8.8.8.8",
        "1.1.1.1",
        "100.63.255.255",
        "100.128.0.1",
        "172.15.255.255",
        "172.32.0.1",
        "169.253.255.255",
        "192.0.1.1",
        "198.17.255.255",
        "198.20.0.1",
        "223.255.255.255",
        "2606:4700::1111",
        "64:ff9b::808:808"
      })
  @DisplayName("SC-NOTIF-014 adresse publique conservée")
  void publicAddress(String address) throws UnknownHostException {
    assertThat(resolving(address).resolve(HOST)).containsExactly(ip(address));
  }

  @Test
  @DisplayName("SC-NOTIF-014 réponse mixte : seules les adresses publiques, dans l'ordre")
  void mixed() throws UnknownHostException {
    PublicAddressDnsResolver r = resolving("10.0.0.1", "8.8.8.8", "::1", "1.1.1.1");
    assertThat(r.resolve(HOST)).containsExactly(ip("8.8.8.8"), ip("1.1.1.1"));
    assertThat(r.resolve(HOST, 443))
        .extracting(InetSocketAddress::getAddress)
        .containsExactly(ip("8.8.8.8"), ip("1.1.1.1"));
    assertThat(r.resolve(HOST, 443)).extracting(InetSocketAddress::getPort).containsOnly(443);
  }

  @Test
  @DisplayName("SC-NOTIF-014 hôte inconnu : panne DNS, pas un refus d'adresse")
  void unknownHost() {
    PublicAddressDnsResolver r =
        new PublicAddressDnsResolver(
            new DnsResolver() {
              @Override
              public InetAddress[] resolve(String host) throws UnknownHostException {
                throw new UnknownHostException("inconnu");
              }

              @Override
              public String resolveCanonicalHostname(String host) {
                return host;
              }
            });
    assertThatThrownBy(() -> r.resolve(HOST))
        .isInstanceOf(UnknownHostException.class)
        .isNotInstanceOf(PublicAddressDnsResolver.BlockedAddressException.class);
  }
}
