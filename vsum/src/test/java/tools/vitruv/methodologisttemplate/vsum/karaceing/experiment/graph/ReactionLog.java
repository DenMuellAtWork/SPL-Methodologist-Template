package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.graph;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.message.Message;
import org.eclipse.emf.ecore.EObject;

import tools.vitruv.change.atomic.EChange;
import tools.vitruv.dsls.reactions.runtime.reactions.AbstractReactionsChangePropagationSpecification;

/**
 * Tells which reaction runs on which eChange.
 *
 * <p>The Reactions runtime has no hook for this, so its TRACE log messages are used: "Calling reaction: %s with change:
 * %s" of {@code AbstractReactionsChangePropagationSpecification} before a reaction is called, and "Passed complete
 * precondition check of Reaction mir.reactions.X" of the generated reaction when it fires. While a thread listens, both
 * loggers are set to TRACE and their messages go to its listener instead of the console.
 */
final class ReactionLog {

    /** Is told which reaction is called and which one fires. */
    interface Listener {
        /**
         * Is told that a reaction is called with the eChange; it may not match it.
         *
         * @param eChange the eChange of the VSUM the reaction is called with
         */
        void reactionCalled(EChange<EObject> eChange);

        /**
         * Is told that the reaction called last matched; its routines run now.
         *
         * @param reactionClass the class of the reaction, e.g.
         *                      "mir.reactions.overlapBomToCad.ItemMaterialChangedReaction"
         */
        void reactionFired(String reactionClass);
    }

    private static final String SPECIFICATION_LOGGER = AbstractReactionsChangePropagationSpecification.class.getName();
    /** The parent logger of all generated reactions (their package). */
    private static final String REACTIONS_LOGGER = "mir.reactions";
    /** The start of the message of a reaction that fires; the class of the reaction follows. */
    private static final String FIRED = "Passed complete precondition check of Reaction ";
    /**
     * The listener of this thread. Log4j calls the appender in the thread that logs, so only the reactions of the
     * propagation a thread runs reach its listener, even if other threads propagate at the same time.
     */
    private static final ThreadLocal<Listener> LISTENER = new ThreadLocal<>();
    /** Passes the log events of both loggers to the listener of the thread instead of writing them anywhere. */
    private static final Appender APPENDER = new AbstractAppender("reaction-tracking", null, null, true, Property.EMPTY_ARRAY) {
        /** Passes the log event to the listener of the thread. */
        @Override
        public void append(LogEvent event) {
            dispatch(event);
        }
    };

    static {
        APPENDER.start(); // log4j passes events only to started appenders
    }

    /** Only static methods. */
    private ReactionLog() {
    }

    /**
     * Passes the reactions this thread runs to the listener from now on.
     *
     * @param listener the listener, e.g. an {@link EChangeGraphRecorder}
     */
    static void listen(Listener listener) {
        LISTENER.set(listener);
        configure(true);
    }

    /** Stops passing the reactions this thread runs to its listener, if it has one. */
    static void stopListening() {
        if (LISTENER.get() != null) {
            LISTENER.remove();
            configure(false);
        }
    }

    /**
     * Switches both loggers to TRACE, only to our appender, or back.
     *
     * <p>Switching on adds a logger configuration for each with level TRACE, our appender only and no additivity, so the
     * messages do not reach the console. Switching off removes these configurations again, so the loggers use the
     * configuration of their parents (e.g. the root logger) as before.
     *
     * @param tracing true to switch to TRACE, false to switch back
     */
    private static synchronized void configure(boolean tracing) {
        if (!(LogManager.getContext(false) instanceof LoggerContext context)) {
            throw new IllegalStateException("Log4j core is needed to track the reactions");
        }
        Configuration configuration = context.getConfiguration();
        for (String name : new String[] { SPECIFICATION_LOGGER, REACTIONS_LOGGER }) {
            if (tracing) {
                LoggerConfig logger = new LoggerConfig(name, Level.TRACE, false); // additive false: not to the console
                logger.addAppender(APPENDER, Level.TRACE, null);
                configuration.addLogger(name, logger);
            } else {
                configuration.removeLogger(name);
            }
        }
        context.updateLoggers(); // the loggers take the changed configuration
    }

    /**
     * Passes a log event to the listener of this thread as called or fired reaction.
     *
     * <p>Events of the specification logger with the eChange as second parameter are calls; events of the reactions whose
     * message starts with {@link #FIRED} are firings. Other events and threads without listener are ignored.
     *
     * @param event the log event of one of the two loggers
     */
    @SuppressWarnings("unchecked")
    private static void dispatch(LogEvent event) {
        Listener listener = LISTENER.get();
        if (listener == null) {
            return;
        }
        Message message = event.getMessage();
        if (SPECIFICATION_LOGGER.equals(event.getLoggerName())) {
            Object[] parameters = message.getParameters();
            // "Calling reaction: %s with change: %s": the second parameter is the eChange
            if (parameters != null && parameters.length == 2 && parameters[1] instanceof EChange<?> eChange) {
                listener.reactionCalled((EChange<EObject>) eChange);
            }
        } else if (message.getFormattedMessage().startsWith(FIRED)) {
            listener.reactionFired(message.getFormattedMessage().substring(FIRED.length()).trim());
        }
    }
}
