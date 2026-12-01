package ch.moldexj.debugger;

import com.intellij.debugger.engine.DebugProcessImpl;
import com.intellij.debugger.impl.DebuggerManagerListener;
import com.intellij.debugger.impl.DebuggerSession;
import com.intellij.openapi.project.Project;

/**
 * Hooks the plugin into every Java debug session of the project: adds a {@link MoldableDebugProcessListener} to the
 * session's debug process, which does the actual work.
 */
public final class MoldableExceptionDebuggerManagerListener implements DebuggerManagerListener {

    private final Project project;

    public MoldableExceptionDebuggerManagerListener(Project project) {
        this.project = project;
    }

    /**
     * A Java debug session was created, before its VM attaches. Not {@code sessionAttached}: IntelliJ fires that later
     * on the UI thread, when the program already runs, so an early uncaught exception would be missed.
     */
    @Override
    public void sessionCreated(DebuggerSession session) {
        DebugProcessImpl debuggeeProcess = session.getProcess();
        // The listener lives as long as the debug process; it is dropped with it.
        debuggeeProcess.addDebugProcessListener(new MoldableDebugProcessListener(project, debuggeeProcess));
    }
}
