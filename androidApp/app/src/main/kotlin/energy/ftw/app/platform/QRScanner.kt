package energy.ftw.app.platform

import android.app.Activity
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

/**
 * Reads a pairing QR, or an assistant's consent QR, through the camera.
 * The first code that looks like an FTW link is handed over once.
 *
 * The iPhone runs its own capture session behind the camera permission.
 * Android hands the camera to Google's code scanner, which runs in Play
 * services: the app asks for no camera permission, holds no camera code,
 * and sees only the text of the code that was read. A phone without Play
 * services cannot scan here; a picture of the QR, a pasted link and the
 * short code still work, and need neither the camera nor Play services.
 */
internal object QRScanner {
    fun looksLikePairing(text: String): Boolean = text.contains("ftw.energy") || text.contains("/p#")

    /**
     * Opens the scanner over [activity]. [onCode] gets the first code that
     * looks like an FTW link; another code opens the scanner again, as the
     * iPhone's camera keeps looking. [onCancel] is a closed scanner, and
     * [onUnavailable] a phone that cannot scan now: no Play services, or
     * its scanner not yet installed.
     */
    fun scan(activity: Activity, onCode: (String) -> Unit, onCancel: () -> Unit, onUnavailable: () -> Unit) {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .enableAutoZoom()
            .build()
        val scanner = try {
            GmsBarcodeScanning.getClient(activity, options)
        } catch (_: RuntimeException) {
            onUnavailable()
            return
        }
        scanner.startScan()
            .addOnSuccessListener { code ->
                val text = code.rawValue
                if (text != null && looksLikePairing(text)) onCode(text) else scan(activity, onCode, onCancel, onUnavailable)
            }
            .addOnCanceledListener(onCancel)
            .addOnFailureListener {
                // A scanner Play services has not fetched yet is fetched
                // now, for the next try.
                runCatching {
                    ModuleInstall.getClient(activity).installModules(ModuleInstallRequest.newBuilder().addApi(scanner).build())
                }
                onUnavailable()
            }
    }
}
