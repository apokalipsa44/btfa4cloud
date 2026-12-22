import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';

import { CvContextStore } from '../../core/stores/cv-context.store';
import { modelStars } from '../../core/utils/model-rating';

/**
 * OpenRouter model picker (docs/API.md §3). Independent of the CV and of any analysis: the choice is
 * stored server-side, not part of the analysis payload. A status dot shows readiness; when no model
 * is ready the hint explains why, with a refresh action.
 */
@Component({
  selector: 'app-model-select',
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './model-select.html',
})
export class ModelSelect {
  protected readonly cvContext = inject(CvContextStore);

  onSelect(event: Event): void {
    const value = (event.target as HTMLSelectElement).value;
    if (value) this.cvContext.selectModel(value);
  }

  /** Tooltip: the active id (docs/API.md §3). */
  protected readonly pickerTitle = computed(() => this.cvContext.activeModelId() ?? '');

  /** Model ids prefixed with a heuristic star bar (core/model-rating.ts), precomputed for the template. */
  protected readonly options = computed(() =>
    this.cvContext.models().map((model) => ({
      id: model.id,
      label: `${modelStars(model.id)} ${model.id}`,
    })),
  );

  /** Green when a model is ready, amber while selecting/refreshing, grey with no candidates, red otherwise. */
  protected readonly dotTone = computed(() => {
    const ctx = this.cvContext;
    if (ctx.ready()) return 'bg-emerald-500';
    if (ctx.selecting() || ctx.refreshing()) return 'bg-amber-400';
    if (ctx.models().length === 0) return 'bg-slate-300';
    return 'bg-red-400';
  });
}
