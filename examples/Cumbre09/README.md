# Cumbre 09

Observatorio de radio de alta montaña construido para probar el MCP del Scene Composer original. El proyecto contiene cinco documentos editables, modelos, texturas, audio y un recorrido automático.

| Documento en `assets/Scenes` | Qué observar |
| --- | --- |
| `01-Llegada.j3o` | El rover llega por la pista. La caja cuelga de la grúa. Detrás del radiotelescopio se encuentran la torre de telemetría y los paneles solares. |
| `02-Operacion.j3o` | La antena cambia de orientación. El clip `Barrido de azimut` se puede reproducir desde su AnimComposer. |
| `03-Borrasca.j3o` | Cambian el cielo y las luces. El generador empieza a expulsar humo. |
| `04-Reparacion.j3o` | El rover llega a la plataforma y la caja queda en el suelo. Su ficha contiene las inspecciones guardadas por Codex y Claude Code. |
| `05-Recuperacion.j3o` | Vuelve la luz de día, cesa la emisión de humo y el radiotelescopio queda reorientado. |

## Ver y editar

Abre `Recorrido.mp4` para ver las cinco fases. En el SDK, **Archivo → Abrir proyecto** reconoce la carpeta `Cumbre09`. Los documentos están en **Project Assets → Scenes**. La acción **Ejecutar proyecto** inicia el recorrido autónomo de seis segundos por fase con animación y sonido posicional. Usa el SDK de este repositorio con JDK 25 y sus bibliotecas registradas de jMonkeyEngine 3.10.0-beta2, LWJGL 3 y Minie.

## Qué se comprobó

El MCP montó la escena a partir de modelos procedurales y guardó cada fase mediante el editor. Se probaron en el observatorio el atlas de los paneles, las tangentes y niveles de detalle del receptor, la malla de navegación, la caída de la caja en Bullet, las cuatro ruedas, el historial compartido, el guardado y la reapertura. Codex y Claude Code inspeccionaron la misma caja desde dos clientes reales y guardaron sus entradas. Los cinco documentos se volvieron a abrir desde una copia del proyecto con su propio gestor de assets.

Las carpetas `capturas/AWT` y `capturas/LWJGL` contienen los encuadres de cada visor. Los registros en `pruebas` distinguen la construcción del observatorio de las pruebas especializadas sobre documentos desechables. Ambos recorridos de regresión ejercitaron las 73 herramientas del Scene Composer publicadas por esta versión.

## Reproducir la validación

Con el SDK ya compilado y `JAVA_HOME` apuntando a JDK 25, desde la raíz del repositorio:

```powershell
./jme3-mcp/test/editor/run.ps1 -Observatory -SceneComposerOnly -Viewport panel
./jme3-mcp/test/editor/run.ps1 -Observatory -SceneComposerOnly -Viewport canvas -ClientAcceptance
./jme3-mcp/test/editor/run.ps1 -VerifyObservatory -Viewport canvas
```

La segunda prueba usa las sesiones locales de Codex y Claude Code. Cada ejecución utiliza un perfil temporal bajo `jme3-mcp/build/regression`. El generador de modelos y el recorrido de aceptación están en `jme3-mcp/test/editor/ObservatoryModel.java` y `ObservatoryProbe.java`.
