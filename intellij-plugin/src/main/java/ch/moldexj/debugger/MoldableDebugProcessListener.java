package ch.moldexj.debugger;

import ch.moldexj.debuggee.DebuggeePlan;
import com.intellij.debugger.engine.DebugProcess;
import com.intellij.debugger.engine.DebugProcessImpl;
import com.intellij.debugger.engine.DebugProcessListener;
import com.intellij.debugger.engine.SuspendContext;
import com.intellij.debugger.engine.SuspendContextImpl;
import com.intellij.debugger.impl.PrioritizedTask;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.sun.jdi.ObjectReference;
import com.sun.jdi.event.Event;
import com.sun.jdi.event.EventSet;
import com.sun.jdi.event.ExceptionEvent;
import com.sun.jdi.request.ExceptionRequest;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The plugin's part in one debug session.
 *
 * <ul>
 *   <li>Once the VM is attached, it installs {@link UncaughtMoldableExceptionRequestor}, which makes the debugger stop
 *       at uncaught moldable exceptions without any breakpoint. The JVM decides at the throw whether an exception will
 *       be caught, so that stop is at the throw itself, with the program alive, and the snapshot can run there.</li>
 *   <li>When the debugger stops on an exception (an exception breakpoint or that uncaught stop) and the exception's
 *       chain has views, it opens the moldable views: the exception changes what the debugger shows, as in the
 *       Glamorous Toolkit. Only if {@link #ENABLED_KEY} is on; otherwise the debugger just stops, and the views can
 *       be opened by hand ("Show Moldable Views").</li>
 * </ul>
 */
public final class MoldableDebugProcessListener implements DebugProcessListener {

    private static final Logger LOG = Logger.getInstance(MoldableDebugProcessListener.class);

    /** Run → "Moldable: Open Views Automatically". */
    public static final String ENABLED_KEY = "moldable.exceptions.autoOpen";

    public static boolean isEnabled() {
        return PropertiesComponent.getInstance().getBoolean(ENABLED_KEY, true);
    }

    private final Project project;
    private final DebugProcessImpl debuggeeProcess;
    private final AtomicBoolean installed = new AtomicBoolean();
    /**
     * The plans the uncaught-exception check computed, per exception, for the snapshot after the stop. Valid only
     * while the program is paused (the plan object is kept from the GC until then), so cleared on every resume.
     */
    private final Map<ObjectReference, DebuggeePlan> plans = new ConcurrentHashMap<>();

    public MoldableDebugProcessListener(Project project, DebugProcessImpl debuggeeProcess) {
        this.project = project;
        this.debuggeeProcess = debuggeeProcess;
    }

    @Override
    public void processAttached(@NotNull DebugProcess attached) {
        debuggeeProcess.getManagerThread().schedule(PrioritizedTask.Priority.HIGH, () -> {
            if (installed.compareAndSet(false, true)) {
                try {
                    installRequestor();
                } catch (Exception e) {
                    LOG.warn("Moldable Exceptions: could not register the uncaught-exception request", e);
                }
            }
        });
    }

    @Override
    public void paused(@NotNull SuspendContext suspendContext) {
        if (isEnabled() && suspendContext instanceof SuspendContextImpl context) {
            try {
                onPaused(context);
            } catch (Throwable e) {
                LOG.warn("Moldable Exceptions: could not handle the pause", e);
            }
        }
    }

    @Override
    public void resumed(SuspendContext suspendContext) {
        plans.clear(); // the program may collect the plans now
    }

    /** Called on the debugger manager thread. */
    private void onPaused(SuspendContextImpl suspendContext) {
        EventSet events = suspendContext.getEventSet();
        if (events == null) {
            return; // a pause or a step, not a stop at an event
        }
        for (Event event : events) {
            if (event instanceof ExceptionEvent exceptionEvent) {
                String origin = exceptionEvent.catchLocation() == null ? "uncaught" : "thrown";
                LOG.debug("Moldable Exceptions: exception stop (" + origin + "), taking a snapshot");
                ObjectReference exception = exceptionEvent.exception();
                // Present if the uncaught-exception check stopped here; null at an exception breakpoint.
                DebuggeePlan plan = plans.remove(exception);
                suspendContext.getManagerThread().schedule(
                        new SnapshotCommand(project, suspendContext, null, exception, plan, origin, true));
                return;
            }
        }
    }

    /** Adds an {@link UncaughtMoldableExceptionRequestor} to the debugged program's requests manager. */
    private void installRequestor() {
        UncaughtMoldableExceptionRequestor requestor = new UncaughtMoldableExceptionRequestor(plans);
        // null reference type = every exception type; notifyCaught = false, notifyUncaught = true
        ExceptionRequest request = debuggeeProcess.getRequestsManager().createExceptionRequest(requestor, null, false, true);
        debuggeeProcess.getRequestsManager().enableRequest(request);
        LOG.debug("Moldable Exceptions: uncaught-exception request installed");
    }
}
