# Power Tabmate — Wi-Fi Edition

Proyecto separado en dos aplicaciones que se comunican por la red local:

- `windows/PowerTabmateReceiver`: aplicación para Windows. Muestra un QR con la IP, puerto y una clave aleatoria de emparejamiento; recibe comandos y los envía como atajos de teclado a la ventana activa.
- `android/`: aplicación Android. Escanea el QR, conecta por TCP y presenta los controles táctiles.

No requiere internet durante el uso. Sí se necesita internet para descargar dependencias durante la compilación.

## Funciones incluidas

- Deshacer / rehacer.
- Pincel, borrador, cuentagotas y mano.
- Zoom + / zoom − y panel táctil de zoom por deslizamiento vertical.
- Rotar (atajo `R`).
- `TAB` y `SHIFT + TAB`.
- Emparejamiento por QR con token aleatorio.

> Los atajos se envían a la ventana que tenga el foco en Windows. Los atajos y herramientas pueden variar según la configuración de Clip Studio Paint. Comprueba o cambia las asignaciones dentro de Clip Studio si alguna tecla no coincide.

## Compilar y descargar las dos aplicaciones desde GitHub

1. Crea un repositorio nuevo en GitHub.
2. Sube **todo el contenido de este ZIP**, conservando las carpetas `android`, `windows` y `.github`.
3. Abre la pestaña **Actions**.
4. Ejecuta `Build Power Tabmate Mobile APK` para obtener el APK Android.
5. Ejecuta `Build Power Tabmate PC` para obtener la aplicación Windows.
6. En cada ejecución, abre el resumen y descarga su sección **Artifacts**.

El APK es de depuración (`app-debug.apk`). La aplicación de Windows se publica para Windows x64 como ejecutable autocontenido.

## Primer uso

### En la laptop Windows

1. Descomprime el artefacto `PowerTabmate-PC-Windows-x64`.
2. Ejecuta `PowerTabmateReceiver.exe`.
3. Si Windows Defender Firewall pregunta, permite la comunicación en redes privadas. La app escucha en TCP `8765`.
4. En el desplegable de direcciones, selecciona la IP de la red que compartirán laptop y celular.
5. Pulsa **INICIAR RECEPTOR**. El QR contiene la IP elegida y una clave aleatoria.
6. Pulsa **MINIMIZAR Y USAR CLIP STUDIO** y luego vuelve a Clip Studio Paint. Mantén Clip Studio como ventana activa mientras usas el mando.

### En Android

1. Instala `app-debug.apk`.
2. Conecta el celular a la misma red Wi-Fi que la laptop.
3. Abre Power Tabmate y pulsa **ESCANEAR QR Y CONECTAR**.
4. Acepta el permiso de cámara y escanea el QR de la laptop.
5. Cuando aparezca **Conectado**, vuelve a Clip Studio y prueba los botones.

## Los dos modos Wi-Fi

### Mismo router

Conecta la laptop y el celular a la misma red Wi-Fi. En el programa de Windows selecciona la dirección IPv4 de la tarjeta Wi-Fi de la laptop.

### Punto de acceso móvil de Windows

1. En Windows abre **Configuración → Red e Internet → Zona con cobertura inalámbrica móvil**.
2. Activa la zona y conecta el celular a esa red.
3. En Power Tabmate PC selecciona la dirección de la interfaz del punto de acceso (frecuentemente `192.168.137.1`, pero depende de Windows/configuración).
4. Pulsa iniciar y escanea el QR actualizado.

Si el router tiene activado el aislamiento de clientes, los dispositivos podrían no comunicarse entre sí. En ese caso utiliza el punto de acceso de Windows o desactiva el aislamiento de clientes.

## Seguridad y limitaciones

- El receptor escucha solo en la red local; no está pensado para exponerse a internet.
- El QR contiene un token aleatorio para evitar que cualquier dispositivo de la red envíe comandos sin emparejarse.
- El token cambia al cerrar y volver a abrir la aplicación de Windows; vuelve a escanear el QR si reinicias el receptor.
- Los comandos de teclado se envían a la ventana activa. Si la ventana activa no es Clip Studio Paint, las teclas podrían actuar en otro programa.
- Esta primera versión es una base funcional de emparejamiento y control. No se ha certificado todavía en todas las versiones de Windows, Android o Clip Studio Paint. Hay que probar la conexión real en tus equipos.
