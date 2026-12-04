package dk.ondskabensherre.eventyr;

/**
 * A feature area of the plugin. Modules are enabled in registration order and disabled in reverse.
 * {@link #reload()} is called after content has been reloaded live, so modules rebuild anything derived from it.
 */
public interface Module {

    default void enable() {}

    default void disable() {}

    default void reload() {}
}
