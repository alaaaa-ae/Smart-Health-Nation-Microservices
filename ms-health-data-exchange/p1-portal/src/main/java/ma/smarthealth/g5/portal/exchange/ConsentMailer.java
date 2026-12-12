package ma.smarthealth.g5.portal.exchange;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import java.net.URI;

@Component
public class ConsentMailer {
    private final ObjectProvider<JavaMailSender> mailSenders;
    private final String from;
    private final String publicBaseUrl;

    public ConsentMailer(
            ObjectProvider<JavaMailSender> mailSenders,
            @Value("${app.exchange.mail.from:}") String from,
            @Value("${app.exchange.public-base-url:http://localhost:8013}") String publicBaseUrl) {
        this.mailSenders = mailSenders;
        this.from = from.trim();
        this.publicBaseUrl = publicBaseUrl.replaceAll("/+$", "");
    }

    public void send(String recipient, String token, long expiresInHours) {
        if (from.isBlank()) {
            throw new IllegalStateException("Exchange sender address is not configured");
        }
        URI publicUri = URI.create(publicBaseUrl);
        boolean localHttp = "http".equalsIgnoreCase(publicUri.getScheme())
                && ("localhost".equalsIgnoreCase(publicUri.getHost())
                    || "127.0.0.1".equals(publicUri.getHost()));
        if (!"https".equalsIgnoreCase(publicUri.getScheme()) && !localHttp
                || publicUri.getHost() == null || publicUri.getUserInfo() != null
                || publicUri.getQuery() != null || publicUri.getFragment() != null) {
            throw new IllegalStateException("Consent links require a configured HTTPS public URL");
        }
        JavaMailSender mailSender = mailSenders.getIfAvailable();
        if (mailSender == null) {
            throw new IllegalStateException("SMTP is not configured");
        }
        // URL fragments are not sent in HTTP requests, access logs, or Referer headers.
        String url = publicBaseUrl + "/consent/index.html#" + token;
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(recipient);
        message.setSubject("Demande de partage de documents de santé");
        message.setText("""
                Une demande de partage de documents de santé vous attend.
                Consultez les informations et choisissez explicitement d'accepter ou de refuser :
                %s
                Ce lien expire dans %d heures. Son ouverture seule ne vaut pas accord.
                """.formatted(url, expiresInHours));
        mailSender.send(message);
    }
}
