// Dibuja los gráficos de la página a partir de sus datos, que llegan en bloques
// <script type="application/json" data-grafico="tipo" data-canvas="id del canvas">.
// Los datos no se ejecutan como código, así que la CSP no necesita 'unsafe-inline'.
(function () {
    const soles = new Intl.NumberFormat('es-PE', {style: 'currency', currency: 'PEN'});
    const solesEnteros = new Intl.NumberFormat('es-PE', {style: 'currency', currency: 'PEN', maximumFractionDigits: 0});
    const capitalizar = function (texto) {
        return texto.charAt(0) + texto.slice(1).toLowerCase();
    };

    const dibujantes = {
        estados: function (idCanvas, estados) {
            MenteNovaGraficos.barrasHorizontales(idCanvas,
                estados.map(function (e) { return e.nombre; }),
                estados.map(function (e) { return e.total; }));
        },
        tendencia: function (idCanvas, tendencia) {
            MenteNovaGraficos.lineasPorcentaje(idCanvas, tendencia.map(function (t) { return t.etiqueta; }), [
                {nombre: 'Tasa de inasistencia', valores: tendencia.map(function (t) { return t.tasaInasistencia; })},
                {nombre: 'Tasa de cancelación', valores: tendencia.map(function (t) { return t.tasaCancelacion; })}
            ]);
        },
        ingresosPorMedio: function (idCanvas, medios) {
            MenteNovaGraficos.barrasHorizontales(idCanvas,
                medios.map(function (m) { return capitalizar(m.medioPago); }),
                medios.map(function (m) { return Number(m.monto); }),
                {serie: 'Ingreso pagado', formato: soles.format, formatoEje: solesEnteros.format});
        }
    };

    document.querySelectorAll('script[type="application/json"][data-grafico]').forEach(function (bloque) {
        const dibujar = dibujantes[bloque.dataset.grafico];
        if (!dibujar) {
            console.error('Tipo de gráfico desconocido: ' + bloque.dataset.grafico);
            return;
        }
        try {
            dibujar(bloque.dataset.canvas, JSON.parse(bloque.textContent) || []);
        } catch (error) {
            console.error('No se pudo dibujar el gráfico ' + bloque.dataset.canvas, error);
        }
    });
})();
