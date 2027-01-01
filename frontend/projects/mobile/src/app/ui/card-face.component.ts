import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { AvatarComponent } from '@taskora/core/avatar.component';
import { dueState, formatDue, formatFieldValue } from '@taskora/core/card-format';
import { IconComponent } from '@taskora/core/icon.component';
import { CustomField, Label, PRIORITIES } from '@taskora/core/models';

import { FilesService } from '../core/files.service';
import { CardFace } from '../core/local-store';

/** Une carte dans sa liste. Même contenu que sur le web, sans ses actions. */
@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [AvatarComponent, IconComponent],
  selector: 'tk-card-face',
  styleUrl: './card-face.component.scss',
  templateUrl: './card-face.component.html',
})
export class CardFaceComponent {
  readonly card = input.required<CardFace>();
  readonly fields = input.required<CustomField[]>();
  readonly labelMap = input.required<Map<number, Label>>();
  readonly showNumber = input(true);
  protected readonly chips = computed(() =>
    this.fields().flatMap((field) => {
      const value = formatFieldValue(field, this.card().customValues[field.id]);
      return value ? [{ id: field.id, name: field.name, ...value }] : [];
    }),
  );
  private readonly files = inject(FilesService);
  protected readonly cover = computed(() => this.files.image(this.card().coverImage));
  protected readonly due = computed(() => dueState(this.card()));
  protected readonly dueText = computed(() => {
    const { dueDate } = this.card();
    return dueDate ? formatDue(dueDate) : '';
  });
  protected readonly labels = computed(() =>
    this.card()
      .labelIds.map((id) => this.labelMap().get(id))
      .filter((label) => label !== undefined),
  );
  protected readonly priority = computed(() =>
    this.card().priority === 'none'
      ? null
      : (PRIORITIES.find((priority) => priority.value === this.card().priority) ?? null),
  );
}

/** Ce qu'un lecteur d'écran annonce pour une carte, pictogrammes compris. */
export function describeCard(card: CardFace, labels: Map<number, Label>): string {
  const due = dueState(card);
  const count = (n: number, one: string, many: string) => (n ? `${n} ${n > 1 ? many : one}` : '');
  const priority = PRIORITIES.find((p) => p.value === card.priority);
  return [
    card.title,
    card.completed ? 'Terminée' : '',
    due === 'overdue' ? 'En retard' : '',
    card.dueDate ? `Échéance ${formatDue(card.dueDate)}` : '',
    priority && priority.value !== 'none' ? `Priorité ${priority.label.toLowerCase()}` : '',
    card.labelIds
      .map((id) => labels.get(id)?.name)
      .filter(Boolean)
      .join(', '),
    count(card.commentCount, 'commentaire', 'commentaires'),
    count(card.attachmentCount, 'pièce jointe', 'pièces jointes'),
    card.checklistTotal ? `Checklist ${card.checklistDone} sur ${card.checklistTotal}` : '',
  ]
    .filter(Boolean)
    .join('. ');
}
