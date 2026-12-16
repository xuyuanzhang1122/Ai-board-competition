package com.ym.ai_story_studio_server.validation;

import com.ym.ai_story_studio_server.config.StorageProperties;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import org.springframework.beans.factory.annotation.Autowired;

import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * {@link MediaReferenceUrl} 校验器。
 *
 * <p>同时接受：
 * <ul>
 *   <li>合法的 {@code http://} 或 {@code https://} 绝对 URL；</li>
 *   <li>以 {@code storage.local.url-prefix}（默认 {@code /uploads}）+ {@code /} 开头的站内相对路径，
 *       且不允许路径穿越（{@code ..}、反斜杠、空字节、控制字符或编码后的穿越序列）。</li>
 * </ul>
 */
public class MediaReferenceUrlValidator implements ConstraintValidator<MediaReferenceUrl, String> {

    private static final String DEFAULT_LOCAL_URL_PREFIX = "/uploads";

    @Autowired(required = false)
    private StorageProperties storageProperties;

    public MediaReferenceUrlValidator() {
    }

    MediaReferenceUrlValidator(StorageProperties storageProperties) {
        this.storageProperties = storageProperties;
    }

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null || value.isEmpty()) {
            return true;
        }
        return isValidReferenceUrl(value, resolveLocalPrefix());
    }

    static boolean isValidReferenceUrl(String value, String localUrlPrefix) {
        if (value == null || value.isEmpty()) {
            return true;
        }
        if (containsForbiddenChars(value)) {
            return false;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return isValidHttpUrl(value);
        }
        return isValidLocalStorageUrl(value, localUrlPrefix);
    }

    private String resolveLocalPrefix() {
        String configured = null;
        if (storageProperties != null && storageProperties.getLocal() != null) {
            configured = storageProperties.getLocal().getUrlPrefix();
        }
        return normalizeLocalPrefix(configured);
    }

    static String normalizeLocalPrefix(String configured) {
        if (configured == null || configured.isBlank()) {
            return DEFAULT_LOCAL_URL_PREFIX;
        }
        String trimmed = configured.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        if (trimmed.isEmpty()) {
            return DEFAULT_LOCAL_URL_PREFIX;
        }
        if (!trimmed.startsWith("/")) {
            trimmed = "/" + trimmed;
        }
        return trimmed;
    }

    private static boolean containsForbiddenChars(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c <= 0x20 || c == 0x7f || c == '\\') {
                return true;
            }
        }
        return false;
    }

    private static boolean isValidHttpUrl(String value) {
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            if (scheme == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
                return false;
            }
            if (uri.getHost() == null || uri.getHost().isBlank()) {
                return false;
            }
            uri.toURL();
            return true;
        } catch (URISyntaxException | MalformedURLException | IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean isValidLocalStorageUrl(String value, String localUrlPrefix) {
        String prefix = normalizeLocalPrefix(localUrlPrefix);
        String requiredPrefix = prefix + "/";
        if (!value.startsWith(requiredPrefix) || value.length() <= requiredPrefix.length()) {
            return false;
        }
        if (value.contains("..") || value.contains("\\")) {
            return false;
        }
        String decoded;
        try {
            decoded = URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (containsForbiddenChars(decoded) || decoded.contains("..")) {
            return false;
        }
        if (!decoded.startsWith(requiredPrefix) || decoded.length() <= requiredPrefix.length()) {
            return false;
        }
        String pathPart = stripQueryAndFragment(decoded);
        if (!pathPart.startsWith(requiredPrefix) || pathPart.length() <= requiredPrefix.length()) {
            return false;
        }
        for (String segment : pathPart.substring(requiredPrefix.length()).split("/", -1)) {
            if ("..".equals(segment) || ".".equals(segment)) {
                return false;
            }
        }
        return true;
    }

    private static String stripQueryAndFragment(String value) {
        int queryIdx = value.indexOf('?');
        int hashIdx = value.indexOf('#');
        int cut = value.length();
        if (queryIdx >= 0) {
            cut = Math.min(cut, queryIdx);
        }
        if (hashIdx >= 0) {
            cut = Math.min(cut, hashIdx);
        }
        return value.substring(0, cut);
    }
}
