package ch.moldexj.debugger;

import ch.moldexj.debuggee.DebuggeeMolder;
import ch.moldexj.debuggee.DebuggeePlan;
import com.intellij.debugger.engine.SuspendContextImpl;
import com.intellij.debugger.engine.evaluation.EvaluationContextImpl;
import com.intellij.debugger.engine.events.SuspendContextCommandImpl;
import com.intellij.debugger.settings.DebuggerSettings;
import com.intellij.debugger.ui.breakpoints.FilteredRequestor;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.diagnostic.Logger;
import com.sun.jdi.ObjectReference;
import com.sun.jdi.event.ExceptionEvent;
import com.sun.jdi.event.LocatableEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * Stops the debugger at the throw of an uncaught exception whose chain is moldable, without any breakpoint.
 *
 * <p>When a debug session attaches, the plugin registers its own exception request (uncaught only, all exception
 * types) with IntelliJ's requests manager, the same mechanism breakpoints use. The JVM reports "uncaught" at the throw,
 * so the program is still alive there. This requestor then asks the program for a plan, like a breakpoint condition, and
 * stops only if an exception in the chain has views: its own {@code @DebugView} methods, or static views declared
 * in a view manifest (e.g. for PatternSyntaxException). Other uncaught exceptions behave exactly as without the plugin.
 */
public final class UncaughtMoldableExceptionRequestor implements FilteredRequestor {

    public static final String ENABLED_KEY = "moldable.exceptions.stopOnUncaught";

    private static final Logger LOG = Logger.getInstance(UncaughtMoldableExceptionRequestor.class);

    private final Map<ObjectReference, DebuggeePlan> plans;

    /**
     * @param plans where the plan of a moldable exception is left for the snapshot after the stop, so it is not
     *              computed twice; see {@link MoldableDebugProcessListener}
     */
    public UncaughtMoldableExceptionRequestor(@NotNull Map<ObjectReference, DebuggeePlan> plans) {
        this.plans = plans;
    }

    public static boolean isEnabled() {
        return PropertiesComponent.getInstance().getBoolean(ENABLED_KEY, true);
    }

    @Override
    public String getSuspendPolicy() {
        return DebuggerSettings.SUSPEND_ALL;
    }

    @Override
    public boolean processLocatableEvent(
            @NotNull SuspendContextCommandImpl action,
            @Nullable LocatableEvent event) {
        if (!(event instanceof ExceptionEvent) || !isEnabled()) {
            return false;
        }
        SuspendContextImpl suspendContext = action.getSuspendContext();
        if (suspendContext == null) {
            return false;
        }
        try {
            // Same as a breakpoint condition: evaluate in the paused program, decide whether to stop.
            EvaluationContextImpl context = new EvaluationContextImpl(suspendContext, suspendContext.getFrameProxy());
            ExceptionEvent exceptionEvent = (ExceptionEvent) event;
            // Only the plan: whether to stop. The snapshot is taken after the stop, by SnapshotCommand.
            ObjectReference exception = exceptionEvent.exception();
            DebuggeePlan plan = DebuggeeMolder.plan(context, exception);
            LOG.info("Moldable Exceptions: uncaught " + exception.referenceType().name()
                    + ", moldable=" + plan.moldable());
            if (plan.moldable()) {
                // Kept from the GC until the program resumes, so it is still valid at the snapshot after the stop.
                plans.put(exception, plan);
            }
            return plan.moldable();
        } catch (Exception | LinkageError e) {
            LOG.warn("Moldable Exceptions: could not check the uncaught exception", e);
            return false; // never stop the program because of a plugin problem
        }
    }
}
