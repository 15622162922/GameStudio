package studio.handheld.sidebar;

/** Optional UI host keeps the original javac-only build available. */
public interface SidebarHost {
    boolean isOpen();

    void toggle();

    void closeNow();

    boolean control(int key);

    /** Yield only during the OS prompt. The owner must release the returned lease on finish. */
    default Runnable yieldForCaptureConsent() {
        return null;
    }

    default boolean awaitingCaptureConsent() {
        return false;
    }

    default void destroy() {
        closeNow();
    }

    default void trimMemory() {}
}
