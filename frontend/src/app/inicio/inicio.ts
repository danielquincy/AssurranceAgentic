import { Component, inject } from '@angular/core';
import { SesionService } from '../servicios/sesion.service';

@Component({
  selector: 'app-inicio',
  templateUrl: './inicio.html',
})
export class Inicio {
  private readonly sesion = inject(SesionService);

  protected readonly ejemplos = [
    '¿Qué beneficios contempla la normativa para personas jubiladas?',
    '¿Qué dice la ley sobre la pensión de vejez?',
    '¿Cuáles son los requisitos del subsidio por enfermedad?',
  ];

  protected elegir(texto: string): void {
    void this.sesion.preguntar(texto);
  }
}
