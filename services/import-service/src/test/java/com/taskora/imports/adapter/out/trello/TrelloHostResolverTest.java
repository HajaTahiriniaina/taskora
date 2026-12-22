package com.taskora.imports.adapter.out.trello;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.stream.Stream;
import org.apache.hc.client5.http.DnsResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-IMPORT-030 (critique, I-ADR-4 point 2) — le résolveur de production ne rend que des adresses
 * publiques ; une adresse non publique ne mène à aucune connexion.
 */
class TrelloHostResolverTest {
  private static DnsResolver system(String... addresses) {
    return new DnsResolver() {
      @Override
      public InetAddress[] resolve(String host) throws UnknownHostException {
        InetAddress[] out = new InetAddress[addresses.length];
        for (int i = 0; i < addresses.length; i++) {
          out[i] = InetAddress.getByName(addresses[i]);
        }
        return out;
      }

      @Override
      public String resolveCanonicalHostname(String host) {
        return host;
      }
    };
  }

  static Stream<Arguments> nonPublic() {
    return Stream.of(
            "10.0.0.1",
            "172.16.0.1",
            "172.31.255.254",
            "192.168.1.1",
            "127.0.0.1",
            "127.1.2.3",
            "169.254.169.254",
            "100.64.0.1",
            "0.0.0.0",
            "224.0.0.1",
            "255.255.255.255",
            "::1",
            "::",
            "fc00::1",
            "fd12:3456::1",
            "fe80::1",
            "ff02::1",
            "::ffff:10.0.0.1",
            "::ffff:127.0.0.1",
            "::ffff:169.254.169.254")
        .map(Arguments::of);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("nonPublic")
  @DisplayName("SC-IMPORT-030 adresse non publique : refusée, aucune adresse rendue")
  void refusesNonPublic(String address) {
    TrelloHostResolver resolver = new TrelloHostResolver(system(address));
    assertThatThrownBy(() -> resolver.resolve("trello.com")).isInstanceOf(IOException.class);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-030 nom de la liste blanche résolu vers 10.0.0.1 : aucune adresse, aucune connexion")
  void allowlistedNameToPrivateAddress() {
    TrelloHostResolver resolver = new TrelloHostResolver(system("10.0.0.1"));
    assertThatThrownBy(() -> resolver.resolve("api.trello.com")).isInstanceOf(IOException.class);
  }

  @Test
  @DisplayName("SC-IMPORT-030 adresses mixtes : seules les publiques sont gardées, dans l'ordre")
  void keepsOnlyPublic() throws Exception {
    TrelloHostResolver resolver =
        new TrelloHostResolver(
            system("10.0.0.1", "151.101.1.69", "192.168.0.9", "2606:4700::6810:84e5"));
    InetAddress[] resolved = resolver.resolve("trello.com");
    assertThat(resolved)
        .extracting(InetAddress::getHostAddress)
        .containsExactly("151.101.1.69", "2606:4700:0:0:0:0:6810:84e5");
  }

  @Test
  @DisplayName("SC-IMPORT-030 adresse publique seule : rendue")
  void publicAddressIsKept() throws Exception {
    TrelloHostResolver resolver = new TrelloHostResolver(system("151.101.1.69"));
    assertThat(resolver.resolve("trello.com")).hasSize(1);
  }
}
