package cloud.cholewa.blinds.model;

/**
 * What the status of a Shelly Gen1 roller, read a few seconds after it reported the start of a move
 * a command asked for, says of its motor (HAS-615). A Gen1 roller counts its position from time, so
 * it reports the move whether its motor works or not - the power it draws tells them apart.
 */
public enum MotorVerdict {

    /** Still moving with the power of a motor that works. */
    WORKED,
    /** Still moving with less power than a motor that works draws. */
    NOT_WORKED,
    /**
     * Nothing to judge by: the roller stopped already (a short move, or the limit switch ended a move
     * to where the blind already was), it reported no power, or it could not be read.
     */
    NOT_JUDGED;

    /**
     * Judges the roller by its status.
     *
     * @param state    the {@code state} of the roller - {@code open} or {@code close} while it moves,
     *                 {@code stop} at rest
     * @param power    the power it draws in W; {@code null} when it did not say
     * @param minPower the least power of a motor that works
     */
    public static MotorVerdict of(final String state, final Double power, final double minPower) {
        final boolean moving = "open".equals(state) || "close".equals(state);
        if (!moving || power == null) {
            return NOT_JUDGED;
        }
        return power < minPower ? NOT_WORKED : WORKED;
    }
}
