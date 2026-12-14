package com.ewbible.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.ewbible.app.data.ai.AiRepository
import com.ewbible.app.data.dao.BibleDao
import com.ewbible.app.data.sync.SyncManager

class ChatViewModelFactory(
    private val dao: BibleDao,
    private val aiRepository: AiRepository,
    private val syncManager: SyncManager? = null
) : ViewModelProvider.Factory {

    override fun <T : ViewModel> create(
        modelClass: Class<T>
    ): T {
        if (modelClass == ChatViewModel::class.java) {
            return modelClass.cast(
                ChatViewModel(
                    bibleDao = dao,
                    aiRepository = aiRepository,
                    syncManager = syncManager
                )
            )
        }

        throw IllegalArgumentException(
            "Unknown ViewModel class: ${modelClass.name}"
        )
    }
}
