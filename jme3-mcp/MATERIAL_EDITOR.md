# Material Editor · cobertura del documento .j3m

La unidad de trabajo es una pestaña nativa de Material Editor y su búfer Swing. El historial pertenece a la pestaña. La revisión identifica la apertura del documento y cambia al editarlo, deshacer, rehacer o cambiar el modo de guardado. Un cliente puede releer el documento tras un conflicto y decidir cómo conservar el trabajo concurrente.

| Acción del SDK | Acceso MCP | Comprobación reproducible |
| --- | --- | --- |
| Localizar, crear, abrir, guardar, duplicar y cerrar un material | `list_material_documents`, `create_material`, `open_material`, `save_material`, `save_material_as`, `close_material` | Dos pestañas, borradores y políticas de cierre |
| Nombre, selección de definición y propiedades del material | `get_active_material`, `rename_material`, `change_material_definition`, `reset_material_parameter` | Migración compatible, descarte explícito y reapertura |
| Valores del panel de propiedades | `set_material_color`, `set_material_scalar`, `set_material_vector` | RGBA, booleanos, enteros, flotantes y vectores |
| Selector de textura, arrastre de un asset, inversión y repetición | `list_material_textures`, `set_material_texture`, `reset_material_parameter` | Mapas de proyecto, opciones de muestreo y referencia retirada |
| Guardar una imagen auxiliar en el proyecto | `store_material_texture` recibe un PNG en base64, una revisión y una clave de destino nueva. A continuación se puede asignar con `set_material_texture`. | Importación, asignación, rechazo de sobrescritura y rutas fuera del proyecto |
| Panel de estados adicionales | `set_material_render_state`, lectura en `get_active_material` | Siete controles, persistencia y reversión |
| Miniatura, cuatro modelos, entorno PBR y animación | `get_material_preview`, `set_material_preview`, `capture_material_preview` | Cambios de píxeles y recuperación de shaders |
| Pestañas de diseño y texto, casilla de guardado inmediato | `set_material_editor_options`, `get_material_source` | Cambios de vista y edición de un borrador |
| Leer, corregir y sustituir la fuente | `get_material_source`, `replace_material_source` | Lectura de un borrador incompleto, validación y recuperación |
| Aplicar varias modificaciones | `material_batch` | Parche ordenado y atómico, fallo intermedio y dos clientes con la misma revisión |
| Deshacer y rehacer ediciones del usuario o del agente | `get_material_history`, `undo_material`, `redo_material` | Historial mixto en el propio editor |
| Reutilizar un material de proyecto en geometrías | `assign_material` de Scene Composer y edición del `.j3m` compartido | Dos archivos de escena vuelven a cargar la misma clave de material |

## Edición concurrente

1. Llama a `get_material_source` y conserva `revision` y `text`.
2. Envía `material_batch` con esa revisión y, por ejemplo, `"edits":[{"find":"Color : 1 0 0 1","replace":"Color : 0 1 0 1"}]`. Cada búsqueda debe aparecer exactamente una vez en el resultado del paso anterior. Para proporcionar todo el documento, usa `replace_material_source` con `text`.
3. Un lote válido genera una sola entrada de historial. Usa la revisión devuelta para deshacerlo. Al cambiar de pestaña o recibir un conflicto, vuelve a leer antes de editar. El botón de guardado inmediato determina si la edición también se escribe en disco.

Cuando varias personas o agentes comparten el editor, pasa también `revision` a `save_material`, `save_material_as` y `close_material`. Las herramientas de parámetros de las versiones anteriores actúan sobre la pestaña activa. Para escribir a partir de una lectura previa con protección de revisión se puede usar `material_batch` o `replace_material_source`.

El guardado de una imagen auxiliar es independiente del historial del documento. Los parámetros y formatos disponibles dependen del cargador jME y de la definición elegida. El editor de definiciones y grafos de shaders trabaja sobre `.j3md`. La compresión NVCompress pertenece al menú global de herramientas de texturas.

## Validación

Con PowerShell 7 y JDK 25, desde la raíz del proyecto:

```powershell
.\gradlew.bat --offline mcpDistribution
.\jme3-mcp\test\editor\run.ps1 -Packaged -MaterialOnly -Viewport panel
.\jme3-mcp\test\editor\run.ps1 -Packaged -MaterialOnly -Viewport canvas
.\jme3-mcp\test\editor\run.ps1 -UpdateFrom .\build\distributions\jme3-mcp-3.10.0-r12.zip
```
