package rtg.game;

/** Stable client-facing error code. */
public final class RuleViolation extends RuntimeException {
    public RuleViolation(String code) {
        super(code);
    }
}
