@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package work.notifique_me.nativeapp

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal data class NativeRecipientOption(
    val id: Long,
    val label: String,
    val detail: String? = null,
)

/**
 * Pure reducer for collapsible multi-select recipient selection.
 * Shared across the Message Composer and Schedule Editor to guarantee:
 * - auto-collapse when adding a recipient in default mode;
 * - preserved selections across open/close cycles and multi-select mode;
 * - zero duplicate IDs.
 */
internal object NativeRecipientPickerLogic {
    fun toggle(
        currentIds: Set<Long>,
        targetId: Long,
        multiSelectMode: Boolean,
    ): Pair<Set<Long>, Boolean> {
        if (targetId <= 0L) return currentIds to false
        val alreadySelected = targetId in currentIds
        val nextIds = if (alreadySelected) currentIds - targetId else currentIds + targetId
        val shouldCollapse = !multiSelectMode && !alreadySelected
        return nextIds to shouldCollapse
    }

    fun selectVisible(currentIds: Set<Long>, visibleIds: Iterable<Long>): Set<Long> =
        currentIds + visibleIds.filter { it > 0L }

    fun remove(currentIds: Set<Long>, targetId: Long): Set<Long> = currentIds - targetId
}

@Composable
internal fun NativeRecipientPicker(
    allOptions: List<NativeRecipientOption>,
    selectedIds: Set<Long>,
    search: String,
    isOpen: Boolean,
    multiSelectMode: Boolean,
    singularLabel: String,
    pluralLabel: String,
    onSearchChange: (String) -> Unit,
    onOpenChange: (Boolean) -> Unit,
    onMultiSelectModeChange: (Boolean) -> Unit,
    onSelectedIdsChange: (Set<Long>) -> Unit,
    testTagPrefix: String = "recipient-picker",
) {
    val query = search.trim().lowercase()
    val filteredOptions = allOptions.filter { option ->
        query.isBlank() ||
            "${option.label} ${option.detail.orEmpty()} ${option.id}".lowercase().contains(query)
    }
    val byId = allOptions.associateBy { it.id }
    val selectedList = selectedIds.mapNotNull { id ->
        byId[id] ?: NativeRecipientOption(id, "$singularLabel #$id")
    }

    Column(
        modifier = Modifier.fillMaxWidth().testTag(testTagPrefix),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Always-visible removable chips for selected recipients so the selection stays
        // clearly identifiable even while the list is collapsed.
        if (selectedList.isNotEmpty()) {
            PwaFlowRow(horizontalGap = 6.dp, verticalGap = 6.dp) {
                selectedList.take(12).forEach { option ->
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, Pwa.Border),
                        modifier = Modifier
                            .testTag("$testTagPrefix-chip-${option.id}")
                            .clickable {
                                onSelectedIdsChange(NativeRecipientPickerLogic.remove(selectedIds, option.id))
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                option.label,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text("✕", style = MaterialTheme.typography.labelSmall, color = Pwa.MutedForeground)
                        }
                    }
                }
                if (selectedList.size > 12) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, Pwa.Border),
                    ) {
                        Text(
                            "+${selectedList.size - 12}",
                            style = MaterialTheme.typography.labelMedium,
                            color = Pwa.MutedForeground,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }

        // Collapsible selector trigger button: always visible to reopen or close the list.
        val triggerText = when {
            isOpen -> "Recolher lista (${selectedIds.size} selecionado(s))"
            selectedIds.isEmpty() -> "Selecionar $pluralLabel"
            else -> "+ Adicionar ou editar $pluralLabel (${selectedIds.size} selecionado(s))"
        }
        PwaFlowRow(horizontalGap = 6.dp, verticalGap = 6.dp) {
            PwaOutlineButton(
                text = triggerText,
                onClick = { onOpenChange(!isOpen) },
                modifier = Modifier.testTag("$testTagPrefix-toggle"),
            )
            if (selectedIds.isNotEmpty() && !isOpen) {
                PwaTextButton(
                    text = "Limpar",
                    onClick = { onSelectedIdsChange(emptySet()) },
                    modifier = Modifier.testTag("$testTagPrefix-clear-collapsed"),
                )
            }
        }

        if (isOpen) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, Pwa.Border),
                modifier = Modifier.fillMaxWidth().testTag("$testTagPrefix-list"),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = onSearchChange,
                        modifier = Modifier.fillMaxWidth().testTag("$testTagPrefix-search"),
                        label = { Text("Filtrar $pluralLabel") },
                        singleLine = true,
                    )

                    PwaFlowRow(horizontalGap = 6.dp, verticalGap = 6.dp) {
                        if (multiSelectMode) {
                            PwaPrimaryButton(
                                text = "Seleção múltipla: ativa",
                                onClick = { onMultiSelectModeChange(false) },
                                modifier = Modifier.testTag("$testTagPrefix-multi-toggle"),
                            )
                        } else {
                            PwaOutlineButton(
                                text = "Seleção múltipla",
                                onClick = { onMultiSelectModeChange(true) },
                                modifier = Modifier.testTag("$testTagPrefix-multi-toggle"),
                            )
                        }
                        if (filteredOptions.isNotEmpty()) {
                            PwaOutlineButton(
                                text = "Selecionar todos (${filteredOptions.size})",
                                onClick = {
                                    onSelectedIdsChange(
                                        NativeRecipientPickerLogic.selectVisible(
                                            selectedIds,
                                            filteredOptions.map { it.id },
                                        ),
                                    )
                                    if (!multiSelectMode) onOpenChange(false)
                                },
                                modifier = Modifier.testTag("$testTagPrefix-select-all"),
                            )
                        }
                        if (selectedIds.isNotEmpty()) {
                            PwaTextButton(
                                text = "Limpar (${selectedIds.size})",
                                onClick = { onSelectedIdsChange(emptySet()) },
                                modifier = Modifier.testTag("$testTagPrefix-clear"),
                            )
                        }
                        PwaPrimaryButton(
                            text = if (selectedIds.isNotEmpty()) "Concluir (${selectedIds.size})" else "Fechar",
                            onClick = { onOpenChange(false) },
                            modifier = Modifier.testTag("$testTagPrefix-done"),
                        )
                    }

                    if (filteredOptions.isEmpty()) {
                        Text(
                            "Nenhum destino disponível no seu escopo.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Pwa.MutedForeground,
                        )
                    } else {
                        filteredOptions.forEach { option ->
                            val isSelected = selectedIds.contains(option.id)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("$testTagPrefix-row-${option.id}")
                                    .clickable {
                                        val (nextIds, shouldCollapse) = NativeRecipientPickerLogic.toggle(
                                            selectedIds,
                                            option.id,
                                            multiSelectMode,
                                        )
                                        onSelectedIdsChange(nextIds)
                                        if (shouldCollapse) onOpenChange(false)
                                    }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = {
                                        val (nextIds, shouldCollapse) = NativeRecipientPickerLogic.toggle(
                                            selectedIds,
                                            option.id,
                                            multiSelectMode,
                                        )
                                        onSelectedIdsChange(nextIds)
                                        if (shouldCollapse) onOpenChange(false)
                                    },
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        option.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (isSelected) Pwa.Primary else Color.Unspecified,
                                    )
                                    option.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                                        Text(
                                            detail,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Pwa.MutedForeground,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}
