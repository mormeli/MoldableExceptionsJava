# Moldable Exceptions for IntelliJ IDEA (prototype)

An IntelliJ IDEA plugin that lets **a Java exception decide how it is debugged**, after *moldable exceptions*
(Chiş, Nierstrasz, Gîrba, Onward! 2024; Glamorous Toolkit by feenk).

```java
public final class ApiContractMismatchException extends RuntimeException {

    @DebugView(value = "Diff", priority = 10)
    private DebugViews.View diffView() {
        return DebugViews.diff(expectedJson, actualJson, "Expected contract", "Actual response");
    }

    @DebugView(value = "Mismatches", priority = 20)
    private DebugViews.View mismatchesView() {
        return DebugViews.table(mismatches, column("Path", JsonMismatch::path), column("Problem", JsonMismatch::problem));
    }

    @DebugView(value = "Request", priority = 30)
    private String requestView() { return method + " " + endpoint + " → HTTP " + statusCode; }
}
```

When the debugger stops on an exception whose chain (cause, suppressed) contains such an exception, the
plugin opens its views: the chain on the left, one tab per view on the right. Diffs use IntelliJ's own
diff viewer, with JSON highlighting when it applies.

## View kinds

| Factory | Shown as |
| --- | --- |
| `DebugViews.text(s)` or return a `String` | selectable monospaced text |
| `DebugViews.highlight(s).span(start, end, style, tooltip).caption(c)` | an editor viewer with colored ranges, a tooltip per range, and a caption; short one-line texts are shown larger |
| `DebugViews.diff(expected, actual)` | IntelliJ's diff viewer (JSON highlighted when it applies) |
| `DebugViews.table(items, column(...)...)` | a sortable table |
| `DebugViews.styledTable(items, rowStyle, column(...)...)` | a table with colored rows |

Styles: `error` (red background, wavy underline), `warning`, `ok` (green), `muted` (grey), `strong` (bold), and
`accent1` … `accent6` (distinct colors, e.g. for nesting levels). Every color has a light and a dark variant.

## Views for exceptions you don't own

`DateTimeParseException`, `SQLException`, `HttpClientErrorException` and other library exceptions can't get
`@DebugView` methods of their own. Java has no extension methods, so write a **static** `@DebugView` method that takes
the exception as a parameter marked `@Exception`, in any class of your project:

```java
final class JdkExceptionViews {

    @DebugView(value = "Parse position", priority = 10)
    static String parsePosition(@Exception DateTimeParseException e) {
        return e.getParsedString() + "\n" + "~".repeat(e.getErrorIndex()) + "^";
    }
}
```

The debugged program finds these methods in the view manifests on its classpath, written at compile time by
`moldable-views-processor` (see below); nothing has to be registered. They show up for every exception in the chain that matches the
parameter type, so a view for `SQLException` also applies to its subclasses. The class only has to be on the debugged
program's classpath (main sources, not test sources, unless you are debugging a test).

`samples/checkout-demo` has `DateTimeParseExceptionViews` (the parse position, and a table of which common date formats accept
the input) and `DateTimeParseExceptionDemo`, which throws an uncaught `DateTimeParseException`. The debugger stops inside `java.time`
where it is thrown, and the views open there.

## Data from the debugger

Views run in the debugged program and only see what the exception knows. More parameters, marked with an annotation,
ask the debugger for what it knows. `@StackFrames` gives the stack of the throwing thread with `this`, the arguments
and the local variables of each frame, as **live objects**:

```java
@DebugView(value = "Throw site", priority = 20)
static DebugViews.View throwSite(@Exception ConstraintViolationException e, @StackFrames(depth = 3) DebugStack stack) {
    DebugLocal user = stack.frames().get(0).local("falscherBenutzer");   // the User that failed validation
    ...
}
```

`DebugStack`, `DebugFrame` and `DebugLocal` are interfaces in `moldable-views`; the view receives a proxy, so an own
interface with the same methods works too, and `Map` or `Object` get the raw data. The stack exists only while the
debugger is stopped at the throw of that exception: for a cause in the chain, or when the views are opened by hand at a
breakpoint, the tab says why it is not available. The debugged program first says which data the views that apply to the
exception need; the plugin resolves each request once per stop and sends the results back with the call that runs the
views.

`@StackFrames(depth = n, fields = true)` adds the fields of `this` in each frame (`DebugFrame.fields()`). The debugger
reads them, so this includes private fields of JDK classes, which a view cannot read by reflection. The regex views in
`samples/checkout-demo` use it for exceptions thrown inside a library: `PatternSyntaxExceptionViews` doesn't re-parse
the pattern. It shows what `java.util.regex.Pattern`'s parser was doing from its own frames (which group, character
class or repetition it was in, with its locals) and fields (position, flags, named groups so far), and the line of our
code that passed the regex, with a literal replacement for it (`template.replace("{name}", "Ada")`).

New parameter annotations are added in the plugin: a `DebuggerDataProvider` reads the annotation (`parse`) and resolves
it with JDI (`provide`), registered in `DebuggerDataProviders` (`ch.moldexj.data`).

## Views in jars: the view manifest

`moldable-views-processor` is an annotation processor that writes `META-INF/moldexj/views`: every `@DebugView` method
of the compilation with the annotations of its parameters. Register it explicitly (Gradle and javac 23+ don't run
processors from the compile classpath):

```kotlin
dependencies {
    implementation("ch.moldexj:moldable-views")
    annotationProcessor("ch.moldexj:moldable-views-processor")
}
```

The helper reads all manifests on the debugged program's classpath; the plugin itself does not search for views. So
a **library can ship views for its own exceptions**, and they work even in jars the IntelliJ project does not know.
Parameter annotations are not retained at run time, so **a view with parameters needs the processor**, also in your
own project: without a manifest such a view says so instead of running. The processor works with Gradle's incremental compilation;
a project with its own `DebugView` annotation passes `-Amoldexj.debugView=com.acme.DebugView`.

## Without a debugger

A program that depends on `moldable-views-rt` can print the views of its exceptions itself, as one JSON line per
exception:

```java
ExceptionPrinter.install();     // uncaught exceptions that have views
ExceptionPrinter.print(e);      // a caught exception
```

```
[moldex] {"chain":[{"label":"Exception","type":"...OrderRejectedException","moldable":true,"views":[{"title":"Stock","kind":"table",...}]}],"notes":[]}
```

Without a debugger a view only sees the exception itself; views that need `@StackFrames` or `@PsiQuery` say so
instead of running. See [the runtime's README](moldable-views-rt/README.md#without-a-debugger) and
`samples/console-demo`.

### Reading a log in IntelliJ

The tool window **Moldable Log** (left side) lists the exceptions of a log file: **Open Log File...** reads every
line that contains `[moldex] {...}`, wherever it is in the line, and ignores the rest of the file. Selecting an
exception, or stepping with **Previous / Next Exception**, does two things:

- it opens the code of the innermost stack frame whose class is in the project's sources, and
- it shows the views in the same dialog the debugger uses.

The views are the ones the program molded when it printed the line, so the program does not have to run, and views
that needed the debugger stay `unavailable`. **Reload** reads the file again. Try it with
[samples/console-demo/sample.log](samples/console-demo/sample.log), the output of `samples/console-demo`.

## Layout

| Module | Runs in | Role |
| --- | --- | --- |
| `moldable-views` | your app (Java 8+) | `@DebugView` and `DebugViews.text / diff / table`: what you need to write views. With this module alone, the plugin injects the runtime when you debug. |
| `moldable-views-processor` | your build (javac 8+) | Annotation processor that writes the view manifest. |
| `moldable-views-rt` | your app, as a dependency (it brings `moldable-views` along) or injected by the plugin | The runtime. `ExceptionMolder`: `plan` finds the views of the chain and the debugger data they need, `mold` calls the `@DebugView` methods with their parameters and returns one JSON string. Also home of `ViewManifest`, the manifest format the processor, the plugin and the helper share. See [its README](moldable-views-rt/README.md). |
| `intellij-plugin` | IntelliJ IDEA | Loads the helper into the paused JVM, shows the dialog, opens it automatically at exception stops. Reads log files with `[moldex]` lines (tool window Moldable Log). |
| `samples/checkout-demo` | – | Throws an `ApiContractMismatchException`, wraps it in an `IllegalStateException` that nothing catches. |

## Try it

1. Open this folder in IntelliJ IDEA 2025.3 or later as a Gradle project. The build needs Gradle 9 (the wrapper is
   set to 9.1.0) and a JDK 21.
2. Run the Gradle task **intellij-plugin › intellijPlatform › runIde**. A second IDE starts with the plugin.
3. In that IDE, open this same folder and debug `demo.Main`, `demo.DateDemo` or `demo.PatternDemo`. No breakpoint
   is needed: the debugger stops where the uncaught exception is thrown, and the views open.

**Stopping without a breakpoint.** When a debug session starts, the plugin registers its own request for uncaught
exceptions (the mechanism IntelliJ's breakpoints use internally). At such an exception it takes the snapshot, like a
breakpoint condition, and stops only if the chain has views. Uncaught exceptions without views behave as before, and
your breakpoint settings are not touched. Switch it off with **Run → Moldable: Stop at Uncaught Moldable Exceptions**.

You can also open the views by hand: right-click any exception in the Variables view → **Show Moldable Views**.
**Run → Moldable: Open Views Automatically** controls whether the dialog opens by itself when the debugger stops on a
moldable exception, at one of your exception breakpoints or at the stop without a breakpoint. Off, the debugger just
stops there, and **Show Moldable Views** opens the views by hand.

## Why the stop is at the throw site

The JVM decides "uncaught" **at the throw**: before unwinding, JVMTI looks for a handler and reports the catch
location (none means uncaught). An exception breakpoint set to "Uncaught" therefore stops at the throw site, with
the program alive, and the helper can run there. One run is enough, and caught exceptions don't stop the program.

## Design notes

- **The runtime: the program's own, or injected.** If the program depends on `moldable-views-rt`, the plugin uses that
  copy. Otherwise no dependency is needed in the app: the plugin creates a `SecureClassLoader` in the debugged JVM
  (child of the application's class loader), defines every class of `moldable-views-rt` in it from the plugin jar,
  and calls `ExceptionMolder.plan` and `mold`. The runtime never uses a `moldable-views` type directly, see
  [Why duck typing](moldable-views-rt/README.md#why-duck-typing). Defining the module happens once per debug session. The jar lists its classes in
  `META-INF/moldexj/runtime-classes` (generated by the build); the plugin defines superclasses and interfaces first
  (read with ASM), everything else resolves lazily. The module is compiled for Java 8 and uses only the JDK, so it
  loads into any JVM from its bytes alone. IntelliJ's own helper mechanism (`DebuggerUtilsImpl.invokeHelperMethod`)
  is not used: in 2025.3 it only reads helper classes from `idea_rt.jar`.
- **Transport.** Two calls. `plan(exception)` returns a plan whose two fields the plugin reads: `moldable`, and the
  requests for debugger data as JSON. `mold(plan, data, handles)` gets the resolved data as one `byte[]` written with
  `DataOutputStream` and the live objects that data refers to as one `Object[]`: a few JDI calls, whatever the size.
  It answers with one JSON string. The uncaught-exception stop only calls `plan`.
- **Duck typing.** Views are found by an annotation named `DebugView` (`value()` or `title()`, `priority()`).
  View results are read through `kind()`, `text()`, `expected()`, `actual()`, `columns()`, `rows()`. A view
  may also return a `String`, and anything else is shown with `toString()`.
- **Safe.** A view that throws becomes a red error tab; a broken `getMessage()` or `getCause()`, cycles and very
  large values are handled (32 exceptions, depth 12, 100k characters per text, 1,000 table rows).
- **Built-in views** for every exception: Details, Stack trace, and Fields (the exception class's own fields).

## Status: what was tested

- `moldable-views`, `moldable-views-rt` and the ch were compiled (Java 8 bytecode) and run here. The snapshot
  of the ch was checked: chain, cause and suppressed exception, the three views, built-in views. So were the
  guards: a view that throws, a view that returns null, a broken `getMessage()`, a cycle, and a project's own
  `@DebugView` annotation.
- **The plugin itself has not been compiled**: the IntelliJ Platform artifacts could not be downloaded where it
  was written. Every IntelliJ API it uses was checked against the `intellij-community` sources of the 253
  branch (`ClassLoadingUtils.getClassLoader`, `DebugProcess.invokeMethod`, `SuspendContextCommandImpl`, `EvaluationContextImpl`, `XDebuggerTreeActionBase`,
  `DebugProcessListener.paused`, `JavaExceptionBreakpointProperties`, `DiffManager.createRequestPanel`, …).
  Expect small fixes; send the compiler errors.

## Limits and next steps

- **Frameworks catch exceptions.** In Spring, JUnit or executor threads, an exception that escapes your code is
  caught by the framework, so it is not "uncaught" and the plugin does not stop. Use a caught-exception breakpoint for
  the moldable types there; the views still open automatically at that stop.
- **Java modules.** In named modules, private `@DebugView` methods may not be accessible by reflection; they show up
  as error tabs. Make them public or open the package.
- **Remote development (split mode)** is not handled: the action needs the backend `JavaValue`.
- **Kotlin** works too: `@DebugView` on a Kotlin method of an exception class is found the same way.
- Views in jars are found only if the jar was built with `moldable-views-processor`. Methods are matched by name and
  parameter count, so overloads with the same count are not told apart.
- Next: **actions** next to views (for example "accept actual as expected", or re-run a request).
