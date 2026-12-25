package updatetool.common;

import java.net.URI;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Keeps secrets (API keys, PINs, tokens) out of log output.
 * Nothing returned from here ever contains a character of a secret.
 */
public final class Redact {
    private static final String MASK = "<redacted>";
    private static final Pattern SECRET_QUERY = Pattern.compile("(?i)([?&](?:api_key|apikey|pin|token|access_token)=)[^&#\\s]*");
    private static final Pattern SECRET_JSON = Pattern.compile("(?i)(\"(?:api_key|apikey|pin|token|access_token)\"\\s*:\\s*\")[^\"]*(\")");
    private static final Pattern BEARER = Pattern.compile("(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]+");
    private static final Pattern SECRET_ENV_NAME = Pattern.compile("(?i).*(KEY|TOKEN|SECRET|PIN|AUTH|PASSWORD|PASSWD|CREDENTIAL).*");

    private Redact() {}

    /** Describes a secret without revealing it, e.g. {@code <set, 32 chars>}. */
    public static String secret(String value) {
        if (value == null || value.isBlank())
            return "<not set>";
        return "<set, " + value.trim().length() + " chars>";
    }

    /** The URI with the values of secret query parameters blanked out. */
    public static String uri(URI uri) {
        return uri == null ? null : text(uri.toString());
    }

    /** Masks secret query parameters, JSON fields and bearer tokens inside free text such as a URL, a response body or an exception message. */
    public static String text(String text) {
        if (text == null)
            return null;
        String s = SECRET_QUERY.matcher(text).replaceAll("$1" + MASK);
        s = SECRET_JSON.matcher(s).replaceAll("$1" + MASK + "$2");
        return BEARER.matcher(s).replaceAll("$1" + MASK);
    }

    /** A sorted copy of the environment where the values of secret-looking variables are masked. */
    public static Map<String, String> env(Map<String, String> env) {
        var out = new TreeMap<String, String>();
        env.forEach((k, v) -> out.put(k, SECRET_ENV_NAME.matcher(k).matches() ? secret(v) : v));
        return out;
    }
}
