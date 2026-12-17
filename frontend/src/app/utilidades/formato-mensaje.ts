/** Convierte un subconjunto seguro de Markdown a HTML legible. */
export function formatearMensaje(texto: string): string {
  if (!texto) {
    return '';
  }
  const lineas = texto.replace(/\r\n/g, '\n').split('\n');
  const partes: string[] = [];
  let lista: 'ul' | 'ol' | null = null;
  let parrafo: string[] = [];

  const cerrarParrafo = () => {
    if (!parrafo.length) {
      return;
    }
    partes.push(`<p>${enriquecer(parrafo.join(' '))}</p>`);
    parrafo = [];
  };

  const cerrarLista = () => {
    if (!lista) {
      return;
    }
    partes.push(lista === 'ul' ? '</ul>' : '</ol>');
    lista = null;
  };

  for (const cruda of lineas) {
    const linea = cruda.trimEnd();
    const encabezado = /^(#{1,3})\s+(.+)$/.exec(linea.trim());
    const viñeta = /^[-•]\s+(.+)$/.exec(linea.trim());
    const numerada = /^(\d+)[.)]\s+(.+)$/.exec(linea.trim());

    if (!linea.trim()) {
      cerrarParrafo();
      cerrarLista();
      continue;
    }

    if (encabezado) {
      cerrarParrafo();
      cerrarLista();
      const nivel = Math.min(encabezado[1].length, 3);
      partes.push(`<h${nivel}>${enriquecer(escapar(encabezado[2]))}</h${nivel}>`);
      continue;
    }

    if (viñeta) {
      cerrarParrafo();
      if (lista !== 'ul') {
        cerrarLista();
        partes.push('<ul>');
        lista = 'ul';
      }
      partes.push(`<li>${enriquecer(escapar(viñeta[1]))}</li>`);
      continue;
    }

    if (numerada) {
      cerrarParrafo();
      if (lista !== 'ol') {
        cerrarLista();
        partes.push('<ol>');
        lista = 'ol';
      }
      partes.push(`<li>${enriquecer(escapar(numerada[2]))}</li>`);
      continue;
    }

    cerrarLista();
    parrafo.push(escapar(linea.trim()));
  }

  cerrarParrafo();
  cerrarLista();
  return partes.join('');
}

function escapar(valor: string): string {
  return valor
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

/** Negrita solo con **texto**; evita dejar asteriscos sueltos. */
function enriquecer(valor: string): string {
  return valor
    .replace(/\*\*(.+?)\*\*/g, '<strong>$1</strong>')
    .replace(/\*(?!\*)([^*]+)\*(?!\*)/g, '$1');
}
