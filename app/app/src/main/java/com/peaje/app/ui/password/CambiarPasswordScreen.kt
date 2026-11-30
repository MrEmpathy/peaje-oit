package com.peaje.app.ui.password

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.peaje.app.data.ReglasPassword
import com.peaje.app.ui.theme.PeajeTheme

/**
 * @param obligatorio true cuando el usuario entró con una contraseña temporal: no puede volver atrás,
 *   sólo cambiarla o cerrar sesión.
 */
@Composable
fun CambiarPasswordScreen(
    state: CambiarPasswordUiState,
    obligatorio: Boolean,
    onCambio: (CampoPassword, String) -> Unit,
    onGuardar: () -> Unit,
    onVolver: () -> Unit,
) {
    val focusManager = LocalFocusManager.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (!obligatorio) {
                IconButton(onClick = onVolver) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
                }
            }
            Text("Cambiar contraseña", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(
                if (obligatorio) {
                    "Entraste con una contraseña temporal entregada por el administrador. " +
                        "Elige una contraseña nueva para continuar."
                } else {
                    "Al cambiarla se cerrará tu sesión en los demás teléfonos."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            CampoClave(
                valor = state.actual,
                etiqueta = if (obligatorio) "Contraseña temporal" else "Contraseña actual",
                icono = Icons.Filled.Key,
                error = state.errores[CampoPassword.ACTUAL],
                habilitado = !state.cargando,
                onCambio = { onCambio(CampoPassword.ACTUAL, it) },
            )
            CampoClave(
                valor = state.nueva,
                etiqueta = "Nueva contraseña",
                icono = Icons.Filled.Lock,
                error = state.errores[CampoPassword.NUEVA],
                ayuda = ReglasPassword.AYUDA,
                habilitado = !state.cargando,
                onCambio = { onCambio(CampoPassword.NUEVA, it) },
            )
            if (state.nueva.isNotEmpty()) BarraFuerza(state.nueva)
            CampoClave(
                valor = state.confirmar,
                etiqueta = "Repite la nueva contraseña",
                icono = Icons.Filled.Lock,
                error = state.errores[CampoPassword.CONFIRMAR],
                habilitado = !state.cargando,
                imeAction = ImeAction.Done,
                onCambio = { onCambio(CampoPassword.CONFIRMAR, it) },
            )

            state.error?.let { mensaje ->
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.ErrorOutline, contentDescription = null)
                        Text(mensaje, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            Button(
                onClick = {
                    focusManager.clearFocus()
                    onGuardar()
                },
                enabled = !state.cargando,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                if (state.cargando) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    Text("Guardar contraseña", style = MaterialTheme.typography.titleMedium)
                }
            }
            if (obligatorio) {
                TextButton(onClick = onVolver, enabled = !state.cargando, modifier = Modifier.fillMaxWidth()) {
                    Text("Cerrar sesión")
                }
            }
        }
    }
}

@Composable
private fun CampoClave(
    valor: String,
    etiqueta: String,
    icono: ImageVector,
    error: String?,
    habilitado: Boolean,
    onCambio: (String) -> Unit,
    ayuda: String? = null,
    imeAction: ImeAction = ImeAction.Next,
) {
    var visible by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value = valor,
        onValueChange = onCambio,
        label = { Text(etiqueta) },
        leadingIcon = { Icon(icono, contentDescription = null) },
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = if (visible) "Ocultar contraseña" else "Mostrar contraseña",
                )
            }
        },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        isError = error != null,
        supportingText = (error ?: ayuda)?.let { { Text(it) } },
        singleLine = true,
        enabled = habilitado,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Barra que se llena a medida que la contraseña cumple las 5 reglas. */
@Composable
private fun BarraFuerza(password: String) {
    val cumplidas = ReglasPassword.reglasCumplidas(password)
    val (texto, color) = when {
        cumplidas <= 2 -> "Débil" to MaterialTheme.colorScheme.error
        cumplidas <= 4 -> "Media" to MaterialTheme.colorScheme.tertiary
        else -> "Segura" to MaterialTheme.colorScheme.primary
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LinearProgressIndicator(
            progress = { cumplidas / 5f },
            color = color,
            modifier = Modifier.fillMaxWidth(),
        )
        Text("Seguridad: $texto", style = MaterialTheme.typography.labelMedium, color = color)
    }
}

@Preview(showBackground = true)
@Composable
private fun CambiarPasswordPreview() {
    PeajeTheme(darkTheme = false) {
        Surface {
            CambiarPasswordScreen(
                CambiarPasswordUiState(actual = "x", nueva = "Clave#20"),
                obligatorio = true, onCambio = { _, _ -> }, onGuardar = {}, onVolver = {},
            )
        }
    }
}
