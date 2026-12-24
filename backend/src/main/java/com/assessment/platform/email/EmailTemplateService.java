package com.assessment.platform.email;

import com.assessment.platform.entity.UserRole;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

@Service
public class EmailTemplateService {

    private final MailProperties mailProperties;

    public EmailTemplateService(MailProperties mailProperties) {
        this.mailProperties = mailProperties;
    }

    public RenderedEmail renderStudentActivation(String fullName, String activationUrl, long expiryHours) {
        String safeName = escape(fullName);
        String safeUrl = escape(activationUrl);
        String support = escape(mailProperties.getSupportEmail());

        String subject = "Welcome to LearnForge — Activate Your Student Account";
        String html = wrapHtml(
                "Welcome to LearnForge",
                "Student Account Activation",
                "<p>Hello " + safeName + ",</p>"
                        + "<p>Your LearnForge student account has been created. Before you can sign in and access your courses, "
                        + "please activate your account and choose your password.</p>"
                        + ctaButton(safeUrl, "Activate Your Account")
                        + "<p style=\"font-size:13px;color:#57534E;\">If the button above does not work, copy and paste this link into your browser:<br>"
                        + "<span style=\"word-break:break-all;color:#1C1B1A;\">" + safeUrl + "</span></p>"
                        + "<p style=\"font-size:13px;color:#57534E;\"><strong>Link expiry:</strong> This single-use activation link expires in "
                        + expiryHours + " hours.</p>"
                        + "<p style=\"font-size:13px;color:#57534E;\">Need help? Contact university support at " + support + ".</p>");

        String text = "Welcome to LearnForge, " + fullName + "!\n\n"
                + "Your student account has been created. Activate your account and set your password using the link below:\n"
                + activationUrl + "\n\n"
                + "This single-use link expires in " + expiryHours + " hours.\n"
                + "If you need help, contact " + mailProperties.getSupportEmail() + ".\n";

        return new RenderedEmail(subject, html, text);
    }

    public RenderedEmail renderFacultyActivation(String fullName, String activationUrl, long expiryHours) {
        String safeName = escape(fullName);
        String safeUrl = escape(activationUrl);
        String support = escape(mailProperties.getSupportEmail());

        String subject = "Welcome to LearnForge Faculty Portal — Activate Your Account";
        String html = wrapHtml(
                "Welcome to LearnForge Faculty Portal",
                "Faculty Account Activation",
                "<p>Hello " + safeName + ",</p>"
                        + "<p>Your LearnForge faculty account has been provisioned. Please activate your account and set your "
                        + "password to manage course offerings, deadlines, and student progress.</p>"
                        + ctaButton(safeUrl, "Activate Faculty Account")
                        + "<p style=\"font-size:13px;color:#57534E;\">If the button above does not work, copy and paste this link into your browser:<br>"
                        + "<span style=\"word-break:break-all;color:#1C1B1A;\">" + safeUrl + "</span></p>"
                        + "<p style=\"font-size:13px;color:#57534E;\"><strong>Link expiry:</strong> This single-use activation link expires in "
                        + expiryHours + " hours.</p>"
                        + "<p style=\"font-size:13px;color:#57534E;\">After activating, sign in with your institutional email at "
                        + escape(mailProperties.getPublicBaseUrl()) + "/login. Support: " + support + ".</p>");

        String text = "Welcome to LearnForge Faculty Portal, " + fullName + "!\n\n"
                + "Activate your faculty account and set your password using this link:\n"
                + activationUrl + "\n\n"
                + "This single-use link expires in " + expiryHours + " hours.\n"
                + "After activating, sign in at " + mailProperties.getPublicBaseUrl() + "/login.\n"
                + "Support: " + mailProperties.getSupportEmail() + "\n";

        return new RenderedEmail(subject, html, text);
    }

    public RenderedEmail renderActivationResend(String fullName, UserRole role, String activationUrl, long expiryHours) {
        if (role == UserRole.FACULTY) {
            return renderFacultyActivation(fullName, activationUrl, expiryHours);
        }
        return renderStudentActivation(fullName, activationUrl, expiryHours);
    }

    public RenderedEmail renderActivationReminder(String fullName, String activationUrl, long expiryHours) {
        String safeName = escape(fullName);
        String safeUrl = escape(activationUrl);
        String support = escape(mailProperties.getSupportEmail());

        String subject = "Reminder: Activate Your LearnForge Account";
        String html = wrapHtml(
                "LearnForge Account Reminder",
                "Complete Your Account Activation",
                "<p>Hello " + safeName + ",</p>"
                        + "<p>Your LearnForge account is still awaiting activation. Use the link below to set your password "
                        + "and get started.</p>"
                        + ctaButton(safeUrl, "Activate Account")
                        + "<p style=\"font-size:13px;color:#57534E;\">This single-use link expires in " + expiryHours + " hours.</p>"
                        + "<p style=\"font-size:13px;color:#57534E;\">Need help? Contact support at " + support + ".</p>");

        String text = "Hello " + fullName + ",\n\n"
                + "Your LearnForge account is still awaiting activation. Activate it here:\n"
                + activationUrl + "\n\n"
                + "This link expires in " + expiryHours + " hours.\n"
                + "Support: " + mailProperties.getSupportEmail() + "\n";

        return new RenderedEmail(subject, html, text);
    }

    public RenderedEmail renderPasswordReset(String fullName, String resetUrl, long expiryHours) {
        String safeName = escape(fullName);
        String safeUrl = escape(resetUrl);
        String support = escape(mailProperties.getSupportEmail());

        String subject = "LearnForge — Password Reset Request";
        String html = wrapHtml(
                "Password Reset Request",
                "Reset Your LearnForge Password",
                "<p>Hello " + safeName + ",</p>"
                        + "<p>We received a request to reset your LearnForge password. Click the button below to choose a new password.</p>"
                        + ctaButton(safeUrl, "Reset Password")
                        + "<p style=\"font-size:13px;color:#57534E;\">If the button above does not work, copy and paste this link into your browser:<br>"
                        + "<span style=\"word-break:break-all;color:#1C1B1A;\">" + safeUrl + "</span></p>"
                        + "<p style=\"font-size:13px;color:#57534E;\"><strong>Link expiry:</strong> This single-use reset link expires in "
                        + expiryHours + " hours. If you did not request a password reset, you can safely ignore this email.</p>"
                        + "<p style=\"font-size:13px;color:#57534E;\">Support: " + support + "</p>");

        String text = "Hello " + fullName + ",\n\n"
                + "We received a request to reset your LearnForge password. Use the single-use link below:\n"
                + resetUrl + "\n\n"
                + "This link expires in " + expiryHours + " hours. If you did not request this, you can safely ignore this email.\n"
                + "Support: " + mailProperties.getSupportEmail() + "\n";

        return new RenderedEmail(subject, html, text);
    }

    private static String wrapHtml(String badge, String heading, String bodyHtml) {
        return "<!DOCTYPE html><html lang=\"en\"><body style=\"margin:0;padding:24px;background-color:#FBF9F5;color:#1C1B1A;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;line-height:1.6;\">"
                + "<div style=\"max-width:580px;margin:0 auto;background-color:#FFFFFF;border:1px solid #E7E1D4;border-radius:10px;overflow:hidden;\">"
                + "<div style=\"background-color:#1C1B1A;padding:20px 24px;border-bottom:4px solid #EAB308;\">"
                + "<span style=\"display:inline-block;background-color:#6D5BD0;color:#FFFFFF;font-size:11px;font-weight:600;padding:4px 10px;border-radius:4px;\">" + badge + "</span>"
                + "<h1 style=\"margin:12px 0 0;font-size:20px;color:#FBF9F5;font-weight:700;\">" + heading + "</h1>"
                + "</div>"
                + "<div style=\"padding:24px;font-size:15px;color:#1C1B1A;\">" + bodyHtml + "</div>"
                + "<div style=\"background-color:#F5F1E8;padding:14px 24px;font-size:12px;color:#57534E;border-top:1px solid #E7E1D4;\">"
                + "LearnForge Assessment Platform · Please do not share single-use security links."
                + "</div></div></body></html>";
    }

    private static String ctaButton(String url, String label) {
        return "<div style=\"margin:24px 0;\">"
                + "<a href=\"" + url + "\" style=\"display:inline-block;background-color:#EAB308;color:#1C1B1A;text-decoration:none;font-weight:700;font-size:14px;padding:12px 22px;border-radius:6px;border:1px solid #1C1B1A;\">"
                + label + "</a></div>";
    }

    private static String escape(String value) {
        return HtmlUtils.htmlEscape(value != null ? value : "");
    }

    public record RenderedEmail(String subject, String htmlBody, String textBody) {
    }
}
