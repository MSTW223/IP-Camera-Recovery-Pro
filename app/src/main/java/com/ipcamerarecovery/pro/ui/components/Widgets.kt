package com.ipcamerarecovery.pro.ui.components

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.StaticLayout
import android.text.TextPaint
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.ipcamerarecovery.pro.R
import com.ipcamerarecovery.pro.ui.theme.CctvSurface

@Composable
fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth().padding(vertical = 5.dp), colors = CardDefaults.cardColors(containerColor = CctvSurface)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

@Composable
fun Field(label: Int, value: String, onChange: (String) -> Unit, number: Boolean = false, secret: Boolean = false, modifier: Modifier = Modifier.fillMaxWidth()) {
    OutlinedTextField(
        value = value, onValueChange = onChange, modifier = modifier, singleLine = true,
        label = { Text(stringResource(label)) },
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (secret) KeyboardType.Password else if (number) KeyboardType.Decimal else KeyboardType.Ascii,
            autoCorrect = false,
        ),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> Chips(options: List<T>, selected: T, label: @Composable (T) -> String, onSelect: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (option in options) {
            FilterChip(selected = option == selected, onClick = { onSelect(option) }, label = { Text(label(option)) })
        }
    }
}

private fun writePdf(context: android.content.Context, uri: Uri, text: String) {
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10f }
    val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, 523).build() // A4 with 36pt margins
    val document = PdfDocument()
    var line = 0
    var number = 1
    while (line < layout.lineCount) {
        val top = layout.getLineTop(line)
        var end = line
        while (end < layout.lineCount && layout.getLineBottom(end) - top <= 770) end++
        val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, number++).create())
        page.canvas.translate(36f, 36f - top)
        page.canvas.clipRect(0, top, 523, layout.getLineBottom(end - 1))
        layout.draw(page.canvas)
        document.finishPage(page)
        line = end
    }
    context.contentResolver.openOutputStream(uri)?.use { document.writeTo(it) }
    document.close()
}

/** Saves a report where the user chooses; needs no storage permission. */
@Composable
fun ExportButtons(name: String, csv: () -> String, report: () -> String) {
    val context = LocalContext.current
    val saved = stringResource(R.string.saved)
    fun finish(action: () -> Unit) {
        val message = runCatching(action).fold({ saved }, { it.message ?: it.javaClass.simpleName })
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
    val csvTarget = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) finish {
            context.contentResolver.openOutputStream(uri)?.use { it.write(("﻿" + csv()).toByteArray()) }
        }
    }
    val pdfTarget = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) finish { writePdf(context, uri, report()) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { csvTarget.launch("$name.csv") }) { Text(stringResource(R.string.export_csv)) }
        OutlinedButton(onClick = { pdfTarget.launch("$name.pdf") }) { Text(stringResource(R.string.export_pdf)) }
    }
}

/** Banners and names come from the network, so spreadsheet formulas are neutralised. */
fun csvRow(vararg cells: Any?): String = cells.joinToString(",") { cell ->
    var v = cell?.toString().orEmpty()
    if (v.firstOrNull() in listOf('=', '+', '-', '@')) v = "'$v"
    "\"" + v.replace("\"", "\"\"") + "\""
}
