import { DestroyRef, inject, Injectable, signal } from '@angular/core';

import { AnalysesStore } from '../stores/analyses.store';
import { AuthService } from '../auth/auth.service';
import { CvContextStore } from '../stores/cv-context.store';
import { CvImprovementStore } from '../stores/cv-improvement.store';
import { AnalysisSummary, CvImprovementState } from '../models/models';

interface DeletedPayload {
  analysisId: string;
}

interface OutputPayload {
  analysisId: string;
  stage: string;
  delta: string;
}

/**
 * The single SSE stream for the whole app (docs/API.md §7). One `EventSource('/api/events')`
 * receives events for every analysis, which removes the per-domain connection limit that used to
 * strand cards on "Reconnecting…". The browser reconnects by itself and replays missed events via
 * `Last-Event-ID`, so nothing here opens or closes per analysis.
 */
@Injectable({ providedIn: 'root' })
export class EventsService {
  private readonly analyses = inject(AnalysesStore);
  private readonly cv = inject(CvContextStore);
  private readonly cvImprovement = inject(CvImprovementStore);
  private readonly auth = inject(AuthService);

  private _disconnected = signal(false);

  /** True only once the connection has been down for more than a few seconds. */
  readonly disconnected = this._disconnected.asReadonly();

  private source: EventSource | null = null;
  private notifyTimer = 0;

  constructor() {
    inject(DestroyRef).onDestroy(() => this.disconnect());
  }

  /** Opens the stream. Idempotent: repeated calls keep the single connection. */
  connect(): void {
    if (this.source) return;
    // EventSource cannot send an Authorization header, so the access token travels as a query
    // parameter; the backend's BearerTokenResolver accepts it for this endpoint (docs/API.md §7).
    const token = this.auth.accessToken();
    const url = token ? `/api/events?access_token=${encodeURIComponent(token)}` : '/api/events';
    const source = new EventSource(url);
    this.source = source;

    source.addEventListener('open', () => {
      if (this.notifyTimer) {
        clearTimeout(this.notifyTimer);
        this.notifyTimer = 0;
      }
      this._disconnected.set(false);
    });

    source.addEventListener('analysis.updated', (event) => {
      const summary = parse<AnalysisSummary>(event);
      if (summary?.id) this.analyses.onAnalysisUpdated(summary);
    });

    source.addEventListener('analysis.deleted', (event) => {
      const payload = parse<DeletedPayload>(event);
      if (payload?.analysisId) this.analyses.onAnalysisDeleted(payload.analysisId);
    });

    // Transient live LLM output: shown while a stage runs, never replayed after a reconnect.
    source.addEventListener('analysis.output', (event) => {
      const payload = parse<OutputPayload>(event);
      if (payload?.analysisId && payload.delta) {
        this.analyses.onAnalysisOutput(payload.analysisId, payload.delta);
      }
    });

    // A `models.updated` event carries no state, so the client re-fetches the model context.
    source.addEventListener('models.updated', () => this.cv.refreshModels());

    // A `cv.updated` event carries no state, so the client re-fetches the active CV (another tab replaced it).
    source.addEventListener('cv.updated', () => this.cv.reloadCv());

    // The standalone CV build streams its full state on every stage change (docs/API.md §10).
    source.addEventListener('cv.improvement.updated', (event) => {
      const state = parse<CvImprovementState>(event);
      if (state?.stage) this.cvImprovement.onUpdated(state);
    });

    // Heartbeat: a liveness signal only, never shown to the user.
    source.addEventListener('ping', () => {
      this._disconnected.set(false);
    });

    source.addEventListener('error', () => {
      // The browser retries on its own; only the connection indicator becomes visible.
      if (!this.notifyTimer) {
        this.notifyTimer = window.setTimeout(() => this._disconnected.set(true), 4000);
      }
    });
  }

  disconnect(): void {
    if (this.notifyTimer) {
      clearTimeout(this.notifyTimer);
      this.notifyTimer = 0;
    }
    this.source?.close();
    this.source = null;
    this._disconnected.set(false);
  }
}

function parse<T>(event: Event): T | null {
  try {
    return JSON.parse((event as MessageEvent<string>).data) as T;
  } catch {
    return null;
  }
}
