package com.alexdyakin.lexicon.lexi

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/**
 * Finds out which city the phone is in, without Play Services' location library, like the Pokemon map.
 *
 * The phone's own address service turns the position into a city. It is an online service, so it gets the position rounded
 * to about a kilometre. The brain only ever gets the city.
 */
/** A position rounded to two decimals, about a kilometre. */
data class ApproximatePosition(val latitude: Double, val longitude: Double)

/** Where the phone is, roughly. [PlaceFinder] in the app; something simpler in tests. */
interface PositionSource {
    /** The phone's position rounded to about a kilometre; null if that is unknown, not allowed or takes too long. */
    suspend fun approximatePosition(): ApproximatePosition?
}

@Singleton
class PlaceFinder @Inject constructor(@ApplicationContext private val context: Context) : PositionSource {

    /** "Chicago, Illinois", or null if that is unknown or takes too long. */
    suspend fun cityAndState(): String? = withTimeoutOrNull(TIMEOUT_MILLIS) {
        try {
            position()?.let { describePlace(addressAt(round(it.latitude), round(it.longitude))) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Lexi", "Could not find the city: ${e.javaClass.simpleName}")
            null
        }
    }

    override suspend fun approximatePosition(): ApproximatePosition? = withTimeoutOrNull(TIMEOUT_MILLIS) {
        try {
            position()?.let { ApproximatePosition(round(it.latitude), round(it.longitude)) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Lexi", "Could not find the position: ${e.javaClass.simpleName}")
            null
        }
    }

    @SuppressLint("MissingPermission") // checked first
    private suspend fun position(): Location? {
        if (!hasPermission(context)) return null
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        val providers = manager.getProviders(true).filter { it != LocationManager.PASSIVE_PROVIDER }
        // An older Android throws for the GPS if only the approximate location was allowed.
        val latest = providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.elapsedRealtimeNanos }
        if (latest != null && ageMillis(latest) < RECENT_MILLIS) return latest
        // All of them at once, and the first answer counts: which one is quick depends on the phone and on being indoors.
        return providers.map { provider -> flow { emit(currentPosition(manager, provider)) }.catch { emit(null) } }
            .merge().filterNotNull().firstOrNull()
    }

    @SuppressLint("MissingPermission") // checked by the caller
    private suspend fun currentPosition(manager: LocationManager, provider: String): Location? =
        suspendCancellableCoroutine { waiting ->
            val cancelling = CancellationSignal()
            waiting.invokeOnCancellation { cancelling.cancel() }
            LocationManagerCompat.getCurrentLocation(manager, provider, cancelling, Runnable::run) {
                if (waiting.isActive) waiting.resume(it)
            }
        }

    private suspend fun addressAt(latitude: Double, longitude: Double): Address? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.US)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return suspendCancellableCoroutine { waiting ->
                geocoder.getFromLocation(latitude, longitude, 1, object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) = waiting.resume(addresses.firstOrNull())
                    override fun onError(errorMessage: String?) = waiting.resume(null)
                })
            }
        }
        @Suppress("DEPRECATION")
        return withContext(Dispatchers.IO) { geocoder.getFromLocation(latitude, longitude, 1)?.firstOrNull() }
    }

    companion object {
        private const val TIMEOUT_MILLIS = 5_000L
        private const val RECENT_MILLIS = 20 * 60_000L

        /** The approximate location is enough. */
        fun hasPermission(context: Context): Boolean = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED

        private fun round(degrees: Double) = (degrees * 100).roundToInt() / 100.0

        private fun ageMillis(location: Location) =
            (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000

        private fun describePlace(address: Address?): String? {
            if (address == null) return null
            val city = address.locality ?: address.subAdminArea ?: return null
            return listOfNotNull(city, address.adminArea).distinct().joinToString()
        }
    }
}
