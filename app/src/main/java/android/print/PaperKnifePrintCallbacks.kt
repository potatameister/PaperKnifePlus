package android.print

/**
 * Wrapper callbacks for PrintDocumentAdapter.
 *
 * The no-arg constructors of PrintDocumentAdapter.LayoutResultCallback and
 * PrintDocumentAdapter.WriteResultCallback are declared `public @hide` in the
 * platform sources, so they exist as public at runtime but appear package-private
 * in the compile-time SDK stubs. Subclassing them from `package android.print`
 * (same approach as Expo / expo-print and flutter_html_to_pdf) allows the
 * overrides to compile while working against the runtime classes.
 */
class PaperKnifeLayoutResultCallback(
    private val onFinished: (PrintDocumentInfo?, Boolean) -> Unit,
    private val onFailed: (CharSequence?) -> Unit,
    private val onCancelled: () -> Unit
) : PrintDocumentAdapter.LayoutResultCallback() {
    override fun onLayoutFinished(info: PrintDocumentInfo?, changed: Boolean) = onFinished(info, changed)
    override fun onLayoutFailed(error: CharSequence?) = onFailed(error)
    override fun onLayoutCancelled() = onCancelled()
}

class PaperKnifeWriteResultCallback(
    private val onFinished: (Array<out PageRange>?) -> Unit,
    private val onFailed: (CharSequence?) -> Unit,
    private val onCancelled: () -> Unit
) : PrintDocumentAdapter.WriteResultCallback() {
    override fun onWriteFinished(pages: Array<out PageRange>?) = onFinished(pages)
    override fun onWriteFailed(error: CharSequence?) = onFailed(error)
    override fun onWriteCancelled() = onCancelled()
}
