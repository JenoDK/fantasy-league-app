package com.jeno.fantasyleague.backend.data.service.email;

import com.jeno.fantasyleague.backend.model.User;
import com.jeno.fantasyleague.exception.EmailException;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import javax.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;

@Service
public class ApplicationEmailService {

	private static final Logger LOG = LogManager.getLogger(ApplicationEmailService.class.getName());

	@Autowired
	private JavaMailSender emailSender;

	public void sendEmail(String subject, String body, User user) {
		sendEmail(subject, body, user.getEmail());
	}

	public void sendEmail(String subject, String body, String email) {
		try {
			SimpleMailMessage message = new SimpleMailMessage();
			message.setFrom("noreply@jenodekeyzer.com");
			message.setSubject(subject);
			message.setTo(email);
			message.setSubject(subject);
			message.setText(body);
			emailSender.send(message);

		} catch (Exception e) {
			LOG.error("Something went wrong while sending the mail", e);
			throw new EmailException("Something went wrong", e);
		}
	}

	/**
	 * Sends a multipart email: mail clients that render HTML show {@code htmlBody}, others fall back to {@code plainTextBody}.
	 */
	public void sendHtmlEmail(String subject, String plainTextBody, String htmlBody, User user) {
		try {
			MimeMessage message = emailSender.createMimeMessage();
			MimeMessageHelper helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
			helper.setFrom("noreply@jenodekeyzer.com");
			helper.setTo(user.getEmail());
			helper.setSubject(subject);
			helper.setText(plainTextBody, htmlBody);
			emailSender.send(message);
		} catch (Exception e) {
			LOG.error("Something went wrong while sending the mail", e);
			throw new EmailException("Something went wrong", e);
		}
	}

	private String getHtmlBody(String body) {
		return "<!doctype html>\n" +
				"<html>\n" +
					"\t<body>" +
						body +
					"</body>\n" +
				"</html>";
	}

}
