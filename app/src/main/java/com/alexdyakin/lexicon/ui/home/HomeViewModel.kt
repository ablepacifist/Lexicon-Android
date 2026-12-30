package com.alexdyakin.lexicon.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alexdyakin.lexicon.data.LexiconIdentity
import com.alexdyakin.lexicon.data.Permissions
import com.alexdyakin.lexicon.data.attempt
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Which of the home tiles only some players get. */
@HiltViewModel
class HomeViewModel @Inject constructor(private val identity: LexiconIdentity) : ViewModel() {
    private val mutableCanManageLights = MutableStateFlow(false)
    val canManageLights: StateFlow<Boolean> = mutableCanManageLights.asStateFlow()

    /** Keeps the last answer when Lexicon can't be asked. */
    fun checkPermissions() = viewModelScope.launch {
        attempt { identity.permissions() }
            .onSuccess { mutableCanManageLights.value = Permissions.MANAGE_LIGHTS in it }
    }
}
