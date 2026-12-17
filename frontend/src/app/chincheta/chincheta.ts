import { Component, input } from '@angular/core';

@Component({
  selector: 'button[appChincheta]',
  template: `
    <svg class="pin-vacio" viewBox="0 0 24 24" aria-hidden="true">
      <path
        d="M9 4.5h6M9.2 4.5v3.1L7.4 10c-.5.5-.7 1.1-.7 1.8V13h10.6v-1.2c0-.7-.3-1.3-.7-1.8l-1.8-2.4V4.5M12 13v6.5"
        fill="none"
        stroke="currentColor"
        stroke-width="1.8"
        stroke-linecap="round"
        stroke-linejoin="round"
      />
    </svg>
    <svg class="pin-lleno" viewBox="0 0 24 24" aria-hidden="true">
      <path
        fill="currentColor"
        d="M14.4 3.4a1 1 0 0 1 1 1v4.2l1.8 1.9c.4.4.6 1 .6 1.6V14h-4.2v6.3a.8.8 0 0 1-1.5.4L11 14H6.2v-1.9c0-.6.2-1.2.6-1.6l1.8-1.9V4.4a1 1 0 0 1 1-1h5z"
      />
    </svg>
    <svg class="soltar" viewBox="0 0 24 24" aria-hidden="true">
      <path
        d="M9 4.5h6M9.2 4.5v3.1L7.4 10c-.5.5-.7 1.1-.7 1.8V13h10.6v-1.2c0-.7-.3-1.3-.7-1.8l-1.8-2.4V4.5M12 13v6.5M5 5l14 14"
        fill="none"
        stroke="currentColor"
        stroke-width="1.8"
        stroke-linecap="round"
        stroke-linejoin="round"
      />
    </svg>
  `,
  host: {
    class: 'chincheta',
    '[class.fijada]': 'fijada()',
    '[attr.aria-pressed]': 'fijada()',
    '[attr.aria-label]': 'fijada() ? "Desfijar" : "Fijar"',
  },
})
export class Chincheta {
  readonly fijada = input(false);
}
