package io.github.akbyk.morningprint.game.engine;

/**
 * Todoist priorities as the app shows them: P1 is urgent. The API numbers them the other way
 * round (API 4 = P1), which is the classic Todoist trap, so convert only through {@link #fromApi}.
 */
public enum Priority {
    P1, P2, P3, P4;

    public static Priority fromApi(int apiPriority) {
        return switch (apiPriority) {
            case 4 -> P1;
            case 3 -> P2;
            case 2 -> P3;
            default -> P4;
        };
    }
}
