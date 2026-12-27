package com.webkreator.qlue;

import com.webkreator.qlue.view.NullView;
import com.webkreator.qlue.view.View;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.catalina.Context;
import org.apache.catalina.startup.Tomcat;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The debugging information that is appended to HTML pages in development mode, when
 * {@code qlue.devmode.debug} is enabled.
 *
 * <p>This needs a real container, because what's being tested is a rule that containers enforce:
 * a response is written using either {@code getWriter()} or {@code getOutputStream()}, never both.
 */
public class DevelopmentInformationTest {

    private static final String HTML = "<html><body>Hello</body></html>";

    @TempDir
    static Path docBase;

    static Tomcat tomcat;

    static int port;

    static final BlockingQueue<String> outcomes = new LinkedBlockingQueue<>();

    /**
     * How the last request ended for the container: "OK", or the exception that Qlue threw.
     */
    String outcome;

    @BeforeAll
    static void startTomcat() throws Exception {
        Path webInf = Files.createDirectories(docBase.resolve("WEB-INF"));

        Files.writeString(webInf.resolve(QlueApplication.PROPERTIES_FILENAME), """
                qlue.devmode.active=on
                qlue.devmode.subnets=127.0.0.1
                qlue.devmode.debug=true
                """);

        Files.writeString(webInf.resolve(QlueApplication.ROUTES_FILENAME), """
                /static/{} static:${webRoot}/static
                /writer %s
                /outputStream %s
                """.formatted(WriterPage.class.getName(), OutputStreamPage.class.getName()));

        Files.writeString(Files.createDirectories(docBase.resolve("static")).resolve("page.html"), HTML);

        tomcat = new Tomcat();
        tomcat.setBaseDir(Files.createDirectories(docBase.resolve("tomcat-base")).toString());

        tomcat.setPort(0);
        tomcat.getConnector().setProperty("address", "127.0.0.1");

        Context context = tomcat.addContext("", docBase.toString());
        Tomcat.addServlet(context, "qlue", new RecordingServlet())
                .addInitParameter("QLUE_APP_CLASS", QlueApplication.class.getName());
        context.addServletMapping("/*", "qlue");

        tomcat.start();
        port = tomcat.getConnector().getLocalPort();
    }

    @AfterAll
    static void stopTomcat() throws Exception {
        if (tomcat != null) {
            tomcat.stop();
            tomcat.destroy();
        }
    }

    @Test
    public void isAppendedToAPageThatUsesTheWriter() throws Exception {
        HttpResponse<String> response = get("/writer");

        assertEquals(200, response.statusCode());
        assertTrue(response.body().startsWith(HTML + "<hr>"), response.body());
    }

    @Test
    public void isNotAppendedToAPageThatUsesTheOutputStream() throws Exception {
        HttpResponse<String> response = get("/outputStream");

        assertEquals(200, response.statusCode());
        assertEquals(HTML, response.body());
    }

    @Test
    public void isNotAppendedToADownloadedFile() throws Exception {
        HttpResponse<String> response = get("/static/page.html");

        assertEquals(200, response.statusCode());
        assertEquals(HTML, response.body());

        // The response is complete by the time Qlue gets to the debugging information,
        // so the client doesn't notice when that fails. Only the container does.
        assertEquals("OK", outcome);
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build()) {
            HttpResponse<String> response = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                            .timeout(Duration.ofSeconds(10))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            outcome = outcomes.poll(10, TimeUnit.SECONDS);
            return response;
        }
    }

    public static class WriterPage extends Page {

        @Override
        public View onGet() throws Exception {
            context.response.setContentType("text/html");
            context.response.getWriter().print(HTML);
            return new NullView();
        }
    }

    public static class OutputStreamPage extends Page {

        @Override
        public View onGet() throws Exception {
            context.response.setContentType("text/html");
            context.response.getOutputStream().print(HTML);
            return new NullView();
        }
    }

    public static class RecordingServlet extends QlueServlet {

        @Override
        protected void service(HttpServletRequest request, HttpServletResponse response)
                throws ServletException, IOException {
            String outcome = "OK";
            try {
                super.service(request, response);
            } catch (ServletException | IOException | RuntimeException e) {
                outcome = e.toString();
                throw e;
            } finally {
                outcomes.add(outcome);
            }
        }
    }
}
