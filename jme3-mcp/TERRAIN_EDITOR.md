# Terrain Editor por MCP

El editor trabaja sobre el primer nodo que implementa `Terrain` que encuentra al recorrer la escena en profundidad. El SDK comparte el visor entre editores. Abrir el archivo con **Edit Terrain** o con `open_terrain` activa sus controladores nativos.

| Hito | Alcance y criterio de aceptación |
| --- | --- |
| 1 · Abrir e inspeccionar | Abrir un terreno existente, identificar el nodo, leer capas y medir alturas conocidas en los dos visores. Rechazar archivos sin terreno y cambios de documento con ediciones pendientes. |
| 2 · Esculpir | Exponer elevar/bajar, suavizar, nivelar, rugosidad y pendiente. Cubrir radio, intensidad, modificadores y ajustes propios de cada pincel. Comparar vértices antes y después y verificar deshacer, rehacer y reapertura por trazo. |
| 3 · Capas y pintura | Añadir y quitar capas, configurar difusa, normal, escala, brillo y proyección triplanar. Pintar y borrar en las capas admitidas por el material. Comprobar canales RGBA de cada mapa de mezcla y su persistencia con el material. |
| 4 · Crear y gestionar documentos | Cubrir creación plana, procedural y desde mapa de alturas, tamaño y resolución, guardado, cierre y reapertura. Integrar las operaciones nativas aplicables de renombrado, cielo y LOD. Verificar los recursos auxiliares y la convivencia con Scene Composer. Documentar las capacidades específicas de terrenos por teselas. |
| 5 · Aceptación y distribución | Contrastar el catálogo con las acciones, atajos y opciones de la versión del SDK. Probar concurrencia, terrenos grandes, recuperación ante fallos de guardado, actualización desde la revisión anterior y un proyecto completo con ambos visores y clientes MCP. |

## Herramientas del primer hito

- `list_scene_documents` enumera proyectos y archivos de modelo candidatos. El contenido del archivo determina si se puede abrir en Terrain Editor.
- `open_terrain {"project":"<ruta de assets devuelta por list_scene_documents>","asset":"Scenes/Landscape.j3o"}` abre el documento y espera a que el visor confirme el editor y el archivo. Se puede omitir el proyecto si ya hay un documento activo en Scene Composer o Terrain Editor. Repetir la apertura del mismo terreno conserva la sesión.
- `get_active_terrain {}` devuelve proyecto, asset, nombre, tipo, índices de hijos desde la raíz del visor, tamaño, transformación mundial y, para TerrainQuad, tamaño de parche. Las capas exponen índice, difusa, normal y escala para los doce slots del material TerrainLighting.
- `sample_terrain_heights {"points":[[0,0],[8,8],[16,16]]}` devuelve alturas de vértices del TerrainQuad finito en el mismo orden. Ambos índices admiten de cero a tamaño menos uno. Cada petición admite entre 1 y 256 puntos. La altura es la muestra cruda del relieve, previa a la transformación mundial. TerrainGrid requiere direccionamiento por teselas y queda fuera de este muestreo.

Las operaciones de creación y renombrado disponibles mediante `process_scene` actúan en Scene Composer. Los pinceles se aplican en el Terrain Editor. Las capas y la pintura de TerrainLighting están disponibles desde r16.

## Escultura e historial (r15)

`sculpt_terrain` aplica una secuencia ordenada de marcas con las acciones del Terrain Editor original. Por ejemplo, `{"brush":"raise","points":[[12,8],[13,8],[14,8]],"radius":6,"strength":0.5}` recorre tres vértices con un pincel circular. Cada punto es un par entero [x,z] en la misma cuadrícula que `sample_terrain_heights`. El cliente proporciona todas las marcas del recorrido. Repetir un punto acumula el efecto. El resultado indica cuántos vértices cambiaron.

| Pincel | Parámetros específicos |
| --- | --- |
| `raise`, `lower`, `smooth` | Elevar, bajar y suavizar los vecinos con el radio y la intensidad indicados. |
| `level` | `height` fija una altura cruda del mapa. Como alternativa, `reference:[x,z]` toma la altura de ese vértice al inicio del trazo. `precise:true` nivela inmediatamente. |
| `rough` | `lacunarity` de 1.1 a 16, `octaves` de 1 a 16 y `density` de 0 a 1. Por defecto se usan 2, 6 y 0.1. |
| `slope` | `reference` y `end` fijan los dos marcadores en vértices distintos. `endHeightOffset` desplaza verticalmente el segundo marcador en unidades del mundo, como las flechas del editor (0,1 por pulsación). Usa `precise` para alcanzar la pendiente inmediatamente y `contain` para restringirla al intervalo entre los marcadores. Un extremo alineado en X o Z reproduce la restricción a un eje. |

El radio está en unidades del terreno escalado y admite hasta 50. La intensidad admite valores mayores que cero y hasta 1. Los booleanos opcionales valen falso por defecto. Se admiten hasta 128 marcas por trazo, en un TerrainQuad finito con escala positiva. Para mantener el visor interactivo, el servidor limita además el trabajo conjunto del radio, las marcas y el cálculo de ruido. Una entrada rechazada conserva el relieve.

`get_terrain_history`, `undo_terrain` y `redo_terrain` usan el historial nativo del documento activo. Un trazo que cambia el relieve genera una entrada y marca el documento como modificado. Un trazo sin efecto conserva el historial. El historial conserva las alturas anteriores y posteriores de los vértices afectados, incluidas las marcas que se solapan. El guardado del documento corresponde a la acción habitual del SDK.

## Capas, material y pintura (r16)

En el terreno activo, `get_active_terrain` indica la capa seleccionada, el brillo, la proyección triplanar y el archivo, formato y dimensiones de cada mapa de mezcla. La numeración de capas es estable aunque haya huecos en la tabla. El material compatible es `Common/MatDefs/Terrain/TerrainLighting.j3md`.

| Herramienta | Ejemplo | Efecto |
| --- | --- | --- |
| `set_terrain_layer` | `{"layer":4,"diffuse":"Textures/rock.png","normal":"Textures/rock-n.png","scale":8}` | Añade o actualiza una capa. Para quitar la normal envía `"normal":null`. El editor admite 12 difusas y un máximo conjunto de 13 difusas y normales. |
| `set_terrain_layer` | `{"layer":4,"alpha":"Textures/blend1.png"}` | Asocia un PNG de proyecto existente cuando falta el mapa de ese grupo. Los mapas de mezcla deben ser distintos entre sí y de las texturas de superficie. |
| `select_terrain_layer` | `{"layer":4}` | Selecciona la fila en el editor original. |
| `paint_terrain` | `{"layer":4,"mode":"paint","points":[[12,8],[13,8]],"radius":6,"strength":0.5}` | Pinta o borra (`erase`) con el pincel nativo. Una llamada es un trazo. Los puntos son índices de la cuadrícula, como en escultura. |
| `set_terrain_surface` | `{"shininess":24,"triplanar":true}` | Cambia brillo y proyección. Cambiar la proyección convierte las escalas de las capas ocupadas. |
| `remove_terrain_layer` | `{"layer":4}` | Elimina la capa y limpia su canal. Conserva los índices de las demás capas. Debe quedar al menos una difusa. |
| `save_terrain` | `{}` | Guarda el documento y los PNG modificados por el mismo recorrido que la acción de guardado del editor. |

Cada cuatro capas comparten un PNG, en orden rojo, verde, azul y alfa. Por ejemplo, la capa 6 utiliza el azul de `AlphaMap_1`. Tanto pintar como borrar conservan los otros tres canales. El historial nativo permite revertir el trazo completo incluso al saturar el color o superponer marcas. Los PNG deben ser RGBA de ocho bits por canal, cargados por el motor como RGBA8 o ABGR8. Cada mapa admite hasta 16 megapíxeles y el servidor limita el área acumulada del trazo. El guardado respeta la orientación de carga de cada PNG.

## Correspondencia con los controles del SDK

| Control del Terrain Editor | Equivalente MCP |
| --- | --- |
| Edit Terrain, asistente de relieve y guardado | `open_terrain`, `create_terrain`, `save_terrain`, `close_terrain`. Para añadir un terreno a una escena en Scene Composer se usa `process_scene`. |
| Botones de altura, radio e intensidad, botón derecho para bajar | `sculpt_terrain` con `raise`, `lower`, `smooth`, `level`, `rough` o `slope`. |
| Ctrl para restringir el trazo, marcadores de nivel y pendiente, C para reiniciar los marcadores, flechas para ajustar la elevación | Cada llamada recibe las marcas del recorrido en orden. Para una recta se proporcionan marcas alineadas. Las referencias, la elevación del extremo, la precisión y la contención se fijan por trazo. |
| Tabla de capas, selector de texturas, botón derecho para borrar, escala, brillo y proyección | `get_active_terrain`, `select_terrain_layer`, `set_terrain_layer`, `remove_terrain_layer`, `paint_terrain`, `set_terrain_surface`. |
| Deshacer y rehacer | `get_terrain_history`, `undo_terrain` y `redo_terrain` utilizan el historial nativo del documento. |
| Cielo, renombrado y procesamiento LOD del SDK | `add_terrain_sky`, `rename_terrain`, `set_terrain_lod`, `generate_terrain_entropy`. |

Los gestos de navegación de cámara con Mayús y la visualización temporal de marcadores pertenecen al visor interactivo. El cliente MCP especifica las posiciones de edición en la cuadrícula. La pintura y la gestión de capas requieren el material TerrainLighting compatible.

## Documentos y operaciones de terreno (r17)

`create_terrain` crea el documento, sus recursos de proyecto y lo abre en Terrain Editor. Por ejemplo, `{"project":"<ruta de assets>","asset":"Scenes/Meseta.j3o","mode":"hills","size":129,"patchSize":33,"alphaSize":256,"hills":24,"seed":41}`. La carpeta del documento debe existir. El proyecto es opcional cuando ya hay un documento de escena o terreno activo. La respuesta enumera los ficheros creados. Se rechazan las colisiones con documentos o texturas existentes.

| Modo | Relieve y opciones |
| --- | --- |
| `flat` | Cuadrícula plana, lista para esculpir. |
| `hills` | Colinas con `hills`, `minRadius`, `maxRadius` y `seed`. También admite el campo histórico `flattening` del asistente, que el SDK utiliza como semilla. |
| `heightmap` | `heightMap` indica una textura cuadrada del proyecto con exactamente `size × size` píxeles. Admite `heightScale` y `smooth` de 0 a 1. |

`size` y `patchSize` cuentan vértices por lado (potencia de dos más uno). `alphaSize` es la resolución de cada mapa RGBA (potencia de dos). Los valores predeterminados son 129, hasta 65 y 256, respectivamente. `name` da nombre al nodo. `texture` asigna la difusa inicial. En su ausencia se copia la textura del SDK al proyecto. Cada documento recibe tres mapas de mezcla propios. `destination` permite especificar un prefijo de recursos alternativo.

| Herramienta | Uso |
| --- | --- |
| `close_terrain` | Sin argumentos rechaza el cierre si hay cambios pendientes. `{"onModified":"save"}` guarda escena y PNG antes de cerrar. `{"onModified":"discard"}` descarta los cambios pendientes. Para reabrir, usa `open_terrain` con el proyecto y el asset. |
| `rename_terrain` | `{"name":"Cumbre"}` cambia el nombre del nodo y copia sus mapas de mezcla a nuevas claves. Las copias incluyen la pintura pendiente en el editor. El archivo de escena conserva su nombre y los PNG originales siguen disponibles para otros documentos y para deshacer. |
| `set_terrain_lod` | `{"enabled":true,"multiplier":3.5}` configura el control de nivel de detalle existente; el multiplicador requiere un calculador por distancia. |
| `generate_terrain_entropy` | Calcula los errores geométricos de los parches para la selección de LOD. Consulta `get_active_terrain.terrain` para ver el número de parches con valores precalculados. |
| `add_terrain_sky` | Añade un cielo como hijo de la raíz de la escena. Admite `texture` y `mode` (SphereMap, EquirectMap o CubeMap), o seis assets `west`, `east`, `north`, `south`, `top` y `bottom`. Opciones comunes: `name`, `flipY` y `normalScale`. Una raíz contenedora permite que cielo y terreno sean hermanos. |

Estas cuatro operaciones de edición comparten el historial nativo. `list_scene_documents` identifica el editor y el estado del documento activo. Puedes abrir el mismo archivo guardado con `open_scene` para continuar en Scene Composer y volver con `open_terrain`.

**Terrenos por teselas.** Un `TerrainGrid` existente se identifica con `tiled:true`. La inspección expone sus parches residentes y la celda si está disponible. Su control de LOD puede configurarse cuando está presente. La creación, los pinceles, la pintura, el renombrado y el cálculo de entropía de este flujo actúan sobre terrenos finitos. La generación y persistencia de teselas dependen del cargador concreto del proyecto.

La prueba específica se ejecuta con `./jme3-mcp/test/editor/run.ps1 -Packaged -TerrainDocumentsOnly -Viewport panel` o `-Viewport canvas`. La regresión completa del Terrain Editor incluye también este recorrido.

## Aceptación final (r18)

Desde la raíz, con JDK 25 y PowerShell 7, compilar el paquete con `.\gradlew.bat mcpDistribution` y ejecutar las siguientes pruebas con el SDK gráfico disponible:

```powershell
./jme3-mcp/test/editor/run.ps1 -Packaged -TerrainAcceptance -Viewport panel -ClientAcceptance
./jme3-mcp/test/editor/run.ps1 -Packaged -TerrainAcceptance -Viewport canvas -ClientAcceptance
./jme3-mcp/test/editor/run.ps1 -TerrainUpgrade -UpdateFrom build/distributions/jme3-mcp-3.10.0-r17.zip
```

Cada ejecución usa un proyecto y un perfil independientes. La aceptación incluye los recorridos de los cuatro hitos anteriores y añade un terreno de 513 × 513 vértices, dos solicitudes simultáneas con el mismo identificador y una comparación de alturas y pintura después de reabrir. La opción `-ClientAcceptance` requiere sesiones de Codex CLI y Claude Code. Cada cliente nivela y guarda una región distinta. El SDK vuelve a abrir el terreno y comprueba ambas elevaciones. La prueba de actualización crea un terreno con r17, lo recupera en r18 y comprueba la desinstalación y la liberación del puerto.

**Prueba reproducible.** Tras compilar con `gradlew.bat mcpDistribution`, ejecutar en PowerShell 7 `./jme3-mcp/test/editor/run.ps1 -Packaged -TerrainOnly -Viewport panel` y repetir con `-Viewport canvas`. El cliente abre el terreno mediante HTTP autenticado y comprueba alturas de un relieve conocido con escala y traslación, bordes y unión de parches, rechazo de entradas inválidas y conservación del archivo. Para escultura, se compara la cuadrícula completa después de cada trazo, deshacer, rehacer y reapertura desde disco. También se comprueba la secuencia de dos trazos en los bordes, incluida una llamada sin efecto entre operaciones de historial.
