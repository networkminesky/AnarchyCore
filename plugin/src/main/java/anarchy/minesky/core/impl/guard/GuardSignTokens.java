package anarchy.minesky.core.impl.guard;

import java.util.Locale;

/**
 * Tokens curtos para a linha da placa virtual.
 *
 * <p>A linha de placa vanilla é limitada por largura (~90px; ~12–15 caracteres
 * dependendo da fonte). Concatenar {@code fallback~nonce-batch} pode estourar
 * esse limite e fazer o cliente truncar o eco, gerando falso positivo. Por isso
 * o nonce efetivo é um token compacto de 6–7 caracteres; o fallback configurado
 * só é usado (truncado) quando não há nonce.</p>
 */
final class GuardSignTokens {

    static final int MAX_SIGN_CHARS = 12;
    private static final int NONCE_CHARS = 6;

    private GuardSignTokens() {}

    static String newSessionNonce(long value) {
        return compact(value, NONCE_CHARS);
    }

    static String batchNonce(String sessionNonce, int batchIndex) {
        String base = sessionNonce == null || sessionNonce.isBlank()
                ? compact(0L, NONCE_CHARS)
                : sessionNonce;
        return base + Integer.toString(Math.max(1, batchIndex), 36).toUpperCase(Locale.ROOT);
    }

    static String effectiveFallback(GuardProbe probe, String nonce) {
        if (nonce != null && !nonce.isBlank()) {
            return truncate(nonce.trim());
        }
        String fallback = probe != null ? probe.fallback() : "";
        return truncate(fallback);
    }

    static String compact(long value, int length) {
        int safeLength = Math.max(4, Math.min(MAX_SIGN_CHARS, length));
        String encoded = Long.toString(value & 0xFFFFFFFFL, 36).toUpperCase(Locale.ROOT);
        if (encoded.length() >= safeLength) {
            return encoded.substring(encoded.length() - safeLength);
        }
        StringBuilder padded = new StringBuilder(safeLength);
        for (int i = encoded.length(); i < safeLength; i++) {
            padded.append('0');
        }
        return padded.append(encoded).toString();
    }

    private static String truncate(String value) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        return trimmed.length() <= MAX_SIGN_CHARS
                ? trimmed
                : trimmed.substring(0, MAX_SIGN_CHARS);
    }
}
