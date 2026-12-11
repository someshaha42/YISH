package app.absentmotion.feature.editor

import app.absentmotion.editor.EditorState

class EditorManager {
    var closeAnyway: Boolean = false
    var closing: Boolean = false

    fun createState(
        id: String,
        scene: app.absentmotion.model.Scene,
        service: EditorService,
        onSaveFailed: () -> Unit,
    ): EditorState {
        val saver = service.createSaver(id, onSaveFailed)
        return EditorState(id, scene, service.store, service.engine, service.settings, saver)
    }
}
