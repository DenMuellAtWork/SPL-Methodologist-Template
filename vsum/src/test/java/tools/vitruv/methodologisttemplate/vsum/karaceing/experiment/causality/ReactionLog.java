package tools.vitruv.methodologisttemplate.vsum.karaceing.experiment.causality;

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
 * Tells which reaction runs on which eChange, from the TRACE log messages of the Reactions runtime and of the generated
 * reactions (they have no other hook):
 * <ul>
 * <li>{@code AbstractReactionsChangePropagationSpecification}: "Calling reaction: %s with change: %s" before every reaction is
 * called with an eChange (its parameters are the reaction and the eChange),</li>
 * <li>every generated reaction: "Passed complete precondition check of Reaction mir.reactions.bom2cad.XReaction" when its
 * trigger and precondition match, right before its routines run.</li>
 * </ul>
 * While {@link #listen} is active, both loggers are set to TRACE and the messages are passed to the listener of the
 * thread instead of being printed; afterwards the log configuration is as before (so the replays are not slowed down).
 */
final class ReactionLog {

    /** Receives the reactions of one thread. */
    interface Listener {
        /** A reaction is called with the eChange; it may not match it (then {@link #reactionFired} does not follow). */
        void reactionCalled(EChange<EObject> eChange);

        /** The reaction called last matched, e.g. "mir.reactions.bom2cad.ParameterValueChangedReaction"; its routines run now. */
        void reactionFired(String reactionClass);
    }

    private static final String SPECIFICATION_LOGGER = AbstractReactionsChangePropagationSpecification.class.getName();
    private static final String REACTIONS_LOGGER = "mir.reactions";
    private static final String FIRED = "Passed complete precondition check of Reaction ";

    private static final ThreadLocal<Listener> LISTENER = new ThreadLocal<>();
    private static final Appender APPENDER = new AbstractAppender("reaction-tracking", null, null, true, Property.EMPTY_ARRAY) {
        @Override
        public void append(LogEvent event) {
            dispatch(event);
        }
    };

    static {
        APPENDER.start();
    }

    /** Only static methods. */
    private ReactionLog() {
    }

    /** Passes the reactions running in this thread to the listener, until {@link #stopListening}. */
    static void listen(Listener listener) {
        LISTENER.set(listener);
        configure(true);
    }

    /** Stops passing the reactions of this thread; does nothing if {@link #listen} was not called. */
    static void stopListening() {
        if (LISTENER.get() != null) {
            LISTENER.remove();
            configure(false);
        }
    }

    /** Adds (TRACE, only to our appender) or removes the configuration of both loggers. */
    private static synchronized void configure(boolean tracing) {
        if (!(LogManager.getContext(false) instanceof LoggerContext context)) {
            throw new IllegalStateException("Log4j core is needed to track the reactions");
        }
        Configuration configuration = context.getConfiguration();
        for (String name : new String[] { SPECIFICATION_LOGGER, REACTIONS_LOGGER }) {
            if (tracing) {
                LoggerConfig logger = new LoggerConfig(name, Level.TRACE, false);
                logger.addAppender(APPENDER, Level.TRACE, null);
                configuration.addLogger(name, logger);
            } else {
                configuration.removeLogger(name);
            }
        }
        context.updateLoggers();
    }

    /** Passes a log message of the reactions to the listener of the thread, if there is one. */
    @SuppressWarnings("unchecked")
    private static void dispatch(LogEvent event) {
        Listener listener = LISTENER.get();
        if (listener == null) {
            return;
        }
        Message message = event.getMessage();
        if (SPECIFICATION_LOGGER.equals(event.getLoggerName())) {
            Object[] parameters = message.getParameters();
            if (parameters != null && parameters.length == 2 && parameters[1] instanceof EChange<?> eChange) {
                listener.reactionCalled((EChange<EObject>) eChange);
            }
        } else if (message.getFormattedMessage().startsWith(FIRED)) {
            listener.reactionFired(message.getFormattedMessage().substring(FIRED.length()).trim());
        }
    }
}
