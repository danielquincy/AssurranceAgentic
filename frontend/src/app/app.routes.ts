import { Routes } from '@angular/router';
import { Chat } from './chat/chat';
import { Inicio } from './inicio/inicio';
import { NormativaLista } from './normativa/normativa-lista';
import { NormativaVisor } from './normativa/normativa-visor';

export const routes: Routes = [
  { path: '', component: Inicio },
  { path: 'c/:id', component: Chat },
  { path: 'normativa', component: NormativaLista },
  { path: 'normativa/ver', component: NormativaVisor },
];
