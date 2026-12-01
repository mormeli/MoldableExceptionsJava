package ch.moldexj.debuggee;

import com.sun.jdi.ObjectReference;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * A {@code MoldPlan} in the debugged JVM. {@link DebuggeeMolder#plan} keeps it from the garbage collector until the
 * suspend context resumes, so it is valid for {@code mold} in the same suspend context.
 *
 * @param reference the plan in the debugged JVM, passed back to {@code mold}
 * @param moldable  true if an exception of the chain has views of its own
 * @param requests  the debugger data the views need; the values go to {@code mold} in this order
 */
public record DebuggeePlan(
        @NotNull ObjectReference reference,
        boolean moldable,
        @NotNull List<DataRequest> requests) {
}
