import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;

/** Faux convertisseur (SC-GW-022) : répond un PDF minimal après DELAY_SECONDS. Test seulement. */
class SlowConverter {
  public static void main(String[] args) throws Exception {
    long delay = Long.parseLong(System.getenv("DELAY_SECONDS"));
    HttpServer server = HttpServer.create(new InetSocketAddress(3000), 0);
    server.setExecutor(Executors.newCachedThreadPool());
    server.createContext(
        "/",
        exchange -> {
          exchange.getRequestBody().readAllBytes();
          try {
            Thread.sleep(delay * 1000);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          byte[] pdf = "%PDF-1.4\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
          exchange.getResponseHeaders().set("Content-Type", "application/pdf");
          exchange.sendResponseHeaders(200, pdf.length);
          exchange.getResponseBody().write(pdf);
          exchange.close();
        });
    server.start();
  }
}
