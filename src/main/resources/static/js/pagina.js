// Comportamientos comunes de las páginas, declarados con atributos data-* en el HTML.
// Reemplazan a los onclick="..." y style="..." en línea, que la política CSP no permite.
(function () {
    // <button data-confirmar="¿Seguro?">: pide confirmación antes de enviar el formulario.
    document.addEventListener('click', function (evento) {
        const elemento = evento.target.closest('[data-confirmar]');
        if (elemento && !window.confirm(elemento.dataset.confirmar)) {
            evento.preventDefault();
        }
    });

    // <button data-imprimir>: abre el diálogo de impresión (o "Guardar como PDF").
    document.querySelectorAll('[data-imprimir]').forEach(function (boton) {
        boton.addEventListener('click', function () {
            window.print();
        });
    });

    // <span data-ancho="42.5">: ancho en porcentaje de las barras de los reportes.
    document.querySelectorAll('[data-ancho]').forEach(function (barra) {
        const porcentaje = Number(barra.dataset.ancho);
        if (Number.isFinite(porcentaje)) {
            barra.style.width = Math.min(Math.max(porcentaje, 0), 100) + '%';
        }
    });

    // <button data-alternar-clave="password">: muestra u oculta la contraseña del campo indicado.
    // Dentro del botón, el icono con data-icono-mostrar se ve con la clave oculta y el de
    // data-icono-ocultar con la clave visible.
    document.querySelectorAll('[data-alternar-clave]').forEach(function (boton) {
        const campo = document.getElementById(boton.dataset.alternarClave);
        if (!campo) {
            return;
        }
        boton.addEventListener('click', function () {
            const mostrar = campo.type === 'password';
            campo.type = mostrar ? 'text' : 'password';
            boton.querySelectorAll('[data-icono-mostrar]').forEach(function (icono) {
                icono.classList.toggle('d-none', mostrar);
            });
            boton.querySelectorAll('[data-icono-ocultar]').forEach(function (icono) {
                icono.classList.toggle('d-none', !mostrar);
            });
            const etiqueta = mostrar ? 'Ocultar contraseña' : 'Mostrar contraseña';
            boton.setAttribute('aria-label', etiqueta);
            boton.setAttribute('title', etiqueta);
            boton.setAttribute('aria-pressed', String(mostrar));
            campo.focus();
        });
    });
})();
