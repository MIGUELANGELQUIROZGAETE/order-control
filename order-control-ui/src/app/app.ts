import { Component } from '@angular/core';
import { Orders } from './orders/orders';

@Component({
  selector: 'app-root',
  imports: [Orders],
  template: '<app-orders />',
})
export class App {}
