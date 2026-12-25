# Testing notes

What this project has learned the hard way about tests that measure rather than
merely pass. Each rule below cost a red gate to learn.

## Every seam needs one test that runs the real default

A seam with a default - a parameter whose value a test can replace - leaves the
default unmeasured unless something runs it. If every test replaces the seam,
the default is covered only when some other test happens to leave it alone, and
whether that happens is luck: covered on one run, missed on the next, and the
coverage gate reads the difference as a regression.

Four arms failed this way in a single morning:

| arm | why it was missed |
| --- | --- |
| `DubRecorder.loop`'s `catch` | reached only by a test racing the half-second read deadline |
| `TrimTimelineView.onDraw`'s `drawBitmap` | the drawing test waited for a background loader and cleared the cache first |
| the loader's stale post | another test's leftover task counted as the post being queued |
| `DubActivity.positionSource`'s default | every test that cared replaced it |

So: when you add a seam, add one test that does not replace it and says what
the real default does. `MicLevelRunner`'s default measurement and
`positionSource`'s default clock are the models.

## One line, one answer

JaCoCo counts lines, so two arms on one line cannot be told apart. A default
like `player?.currentPosition?.toLong() ?: 0L` reads as covered when either
arm runs and missed when neither does, and a test that covers "the default"
covers whichever arm it happened to exercise. `positionSource` cost three
attempts and two wrong reports before that was obvious.

Put each answer on its own line - a named function with an early return - so
the gate can see which arm ran. It is also easier to read.

## A test must state the condition it waits for

`Thread.sleep(500)` is a guess about timing. Wait for the thing instead -
`isMeterRunningForTest`, a chunk count leaving zero, the first published level -
and keep a deadline only as a bound on how long you will wait, never as what you
assert. A deadline that expires is a real failure; a sleep that expires is a
coin flip.

## A gate you have not seen fail is not a gate

Every threshold in this repo was proved by making it go red first: the coverage
ratchet, the same-commit check, the missed-count rule, the JVM and merged
baselines. If you add a check, break it on purpose once and watch it fail.

## Do not keep an arm that cannot be reached

An unreachable branch is dead code wearing a guard's clothes. Either express the
code so the case cannot arise (`first.width.toFloat() / maxOf(1, first.height)`
rather than `if (height > 0) ... else 1f`), or find the input that reaches it.
"Left as a guard" is not an answer.

## Measure the file where it runs

`tools/device-only.txt` says which files are measured on an emulator and by
which instrumented test. A file that needs a device belongs there, not in the
JVM gap list; a file that is half pure and half device should be split so the
pure half is provable on a host.
