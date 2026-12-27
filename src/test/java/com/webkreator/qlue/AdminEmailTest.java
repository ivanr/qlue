package com.webkreator.qlue;

import com.webkreator.qlue.util.EmailSender;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServlet;
import org.apache.commons.mail2.jakarta.SimpleEmail;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Who the administrator emails are from and to, for each of the three ways in which Qlue sends
 * them: after an unhandled exception, on behalf of the application, and as a reminder about the
 * exceptions that have been suppressed.
 *
 * <p>The application under test collects the emails instead of sending them, so that there is no
 * need for an SMTP server, and leaves it to the test to run the reminder task, which otherwise
 * runs on the hour.
 */
public class AdminEmailTest {

    @TempDir
    Path confPath;

    TestApplication app;

    @AfterEach
    public void tearDown() {
        app.destroy();
    }

    @Test
    public void emailsAreSentFromTheConfiguredAddress() throws Exception {
        start("qlue.adminEmail=admin@example.com",
                "qlue.adminEmailFrom=app@example.org");

        app.processUnhandledApplicationException(null, null, new RuntimeException("Oops"));
        app.sendAdminEmail(newApplicationEmail());

        assertEquals(List.of(
                "app@example.org -> [admin@example.com] [QlueApp] Application Exception: Oops",
                "app@example.org -> [admin@example.com] [QlueApp] Hello"), app.sent);
    }

    @Test
    public void urgentEmailsAreSentFromTheConfiguredAddress() throws Exception {
        start("qlue.adminEmail=admin@example.com",
                "qlue.adminEmailFrom=app@example.org",
                "qlue.urgentEmail=urgent@example.com");

        // Only the first exception is reported straight away; the second one
        // is counted, which gives the reminder task something to send.
        app.processUnhandledApplicationException(null, null, new RuntimeException("One"));
        app.processUnhandledApplicationException(null, null, new RuntimeException("Two"));
        app.urgentRemindersTask.run();

        assertEquals(List.of(
                "app@example.org -> [urgent@example.com] [QlueApp] Application Exception: One",
                "app@example.org -> [urgent@example.com] [QlueApp] Suppressed 1 exception(s) in the last period"),
                app.sent);
    }

    @Test
    public void withoutFromAddressTheAdminAddressIsUsed() throws Exception {
        start("qlue.adminEmail=admin@example.com");

        app.sendAdminEmail(newApplicationEmail());

        assertEquals(List.of("admin@example.com -> [admin@example.com] [QlueApp] Hello"), app.sent);
    }

    private void start(String... properties) throws Exception {
        Files.write(confPath.resolve(QlueApplication.PROPERTIES_FILENAME), List.of(properties));

        ServletContext servletContext = mock(ServletContext.class);
        when(servletContext.getRealPath(anyString())).thenReturn(confPath.toString());

        HttpServlet servlet = mock(HttpServlet.class);
        when(servlet.getServletContext()).thenReturn(servletContext);

        app = new TestApplication();
        app.init(servlet);
    }

    private static SimpleEmail newApplicationEmail() {
        SimpleEmail email = new SimpleEmail();
        email.setSubject("Hello");
        return email;
    }

    private static class TestApplication extends QlueApplication {

        final List<String> sent = new ArrayList<>();

        Runnable urgentRemindersTask;

        @Override
        public EmailSender getEmailSender() {
            return email -> {
                sent.add(email.getFromAddress() + " -> " + email.getToAddresses() + " " + email.getSubject());
                return null;
            };
        }

        @Override
        protected void scheduleTask(Runnable maintenanceTask, Date firstTime, long period) {
            urgentRemindersTask = maintenanceTask;
        }
    }
}
