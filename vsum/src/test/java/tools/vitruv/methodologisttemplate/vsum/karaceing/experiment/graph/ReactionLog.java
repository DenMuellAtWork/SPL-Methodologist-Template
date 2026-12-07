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
 * Tells which reaction runs on which eChange, from TRACE log messages (the Reactions runtime has no other hook):
 * "Calling reaction: %s with change: %s" of {@code AbstractReactionsChangePropagationSpecification} before a reaction is
 * called, and "Passed complete precondition check of Reaction mir.reactions.X" of the generated reaction when it fires.
 * While a thread listens, both loggers are set to TRACE and their messages go to its listener instead of the console.
 */
final class ReactionLog {

    interface Listener {
        /** A reaction is called with the eChange; it may not match it. */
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

    private ReactionLog() {
    }

    static void listen(Listener listener) {
        LISTENER.set(listener);
        configure(true);
    }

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
