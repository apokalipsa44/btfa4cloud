import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Component, viewChild } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { AnalysisDetail } from './analysis-detail';
import { AnalysesStore } from '../../core/stores/analyses.store';
import { todayIso } from '../../core/utils/format';
import { CvContextStore } from '../../core/stores/cv-context.store';
import { EventsService } from '../../core/sse/events.service';
import { expectCvContext, seedAnalyses } from '../../testing/workspace';
import { AnalysisDetail as Detail, Suggestion } from '../../core/models/models';

const SUGGESTIONS: Suggestion[] = [
  {
    id: 's1',
    section: 'Skills',
    problem: 'Kubernetes is missing.',
    proposal: 'Group the container skills.',
    before: 'Docker',
    after: 'Docker, Kubernetes',
    priority: 'HIGH',
    needsConfirmation: false,
  },
  {
    id: 's2',
    section: 'Summary',
    problem: 'The summary is generic.',
    proposal: 'Name the stack explicitly.',
    before: '',
    after: '',
    priority: 'MEDIUM',
    needsConfirmation: false,
  },
  {
    id: 's3',
    section: 'Languages',
    problem: 'Reorder the language list.',
    proposal: 'Put the strongest language first.',
    before: 'English',
    after: 'English (C1)',
    priority: 'LOW',
    needsConfirmation: false,
  },
];

function detailResponse(overrides: Partial<Detail> = {}): Detail {
  return {
    id: 'a1',
    title: 'Acme · Senior Java Developer',
    stage: 'AWAITING_REVIEW',
    score: 58,
    shortDescription: 'A backend role using Java and Kubernetes.',
    appliedAt: null,
    progress: 40,
    createdAt: '2026-10-12T10:00:00Z',
    updatedAt: '2026-10-12T10:05:00Z',
    modelId: 'qwen/iq3_s.gguf',
    sourceUrl: null,
    summary: 'Good stack fit.',
    requirements: [],
    matchedKeywords: ['Java'],
    missingKeywords: ['Kubernetes'],
    suggestions: SUGGESTIONS,
    appliedChanges: null,
    resultUrl: null,
    errorCode: null,
    errorMessage: null,
    ...overrides,
  };
}

/** Host that exposes the AnalysisDetail instance to the test. */
@Component({
  imports: [AnalysisDetail],
  template: '<app-analysis-detail />',
})
class Host {
  readonly detail = viewChild(AnalysisDetail);
}

describe('AnalysisDetail review', () => {
  let host: InstanceType<typeof Host>;
  let fixture: ComponentFixture<InstanceType<typeof Host>>;
  let analyses: AnalysesStore;
  let http: HttpTestingController;

  /** Selects an analysis and serves both cache misses so the detail is available. */
  function selectAnalysis(overrides: Partial<Detail> = {}): void {
    const id = overrides.id ?? 'a1';
    analyses.select(id);
    fixture.detectChanges();
    http.expectOne(`/api/analyses/${id}`).flush(detailResponse(overrides));
    fixture.detectChanges();
  }

  function buttonFor(label: string): HTMLButtonElement {
    const buttons = Array.from(
      fixture.nativeElement.querySelectorAll('button'),
    ) as HTMLButtonElement[];
    const found = buttons.find((button) => button.textContent?.includes(label));
    if (!found) throw new Error(`button "${label}" not found`);
    return found;
  }

  function stepButton(index: number): HTMLButtonElement {
    const label = ['Match', 'Review changes', 'Improved CV'][index];
    const button = fixture.nativeElement.querySelector(
      `button[aria-label="Go to step ${index + 1}: ${label}"]`,
    ) as HTMLButtonElement;
    if (!button) throw new Error(`step ${index + 1} button not found`);
    return button;
  }

  /** AWAITING_REVIEW opens on Match; the review controls live on step 2. */
  function openReview(): void {
    stepButton(1).click();
    fixture.detectChanges();
  }

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [Host],
      providers: [provideHttpClient(), provideHttpClientTesting()],
    }).compileComponents();

    analyses = TestBed.inject(AnalysesStore);
    TestBed.inject(CvContextStore);
    http = TestBed.inject(HttpTestingController);

    const created = TestBed.createComponent(Host);
    fixture = created as unknown as typeof fixture;
    host = created.componentInstance;
    expectCvContext(http);
    seedAnalyses(http);
    TestBed.inject(EventsService).disconnect();
    fixture.detectChanges();
  });

  afterEach(() => http.verify());

  it('checks high and medium priority by default and disables apply when empty', () => {
    selectAnalysis();
    openReview();

    expect(host.detail()?.selectedIds()).toEqual(new Set(['s1', 's2']));
    expect(buttonFor('Apply selected changes').disabled).toBe(false);
    expect(buttonFor('Apply selected changes').textContent).toContain('2 of 3 selected');

    host.detail()?.selectNone();
    fixture.detectChanges();
    expect(buttonFor('Apply selected changes').disabled).toBe(true);
  });

  it('applies only the checked suggestions', () => {
    selectAnalysis();
    openReview();

    host.detail()?.toggleSuggestion('s2');
    fixture.detectChanges();

    buttonFor('Apply selected changes').click();
    const request = http.expectOne('/api/analyses/a1/apply');
    expect(request.request.body).toEqual({ approvedSuggestionIds: ['s1'] });
    request.flush({ ...detailResponse(), stage: 'REWRITING', progress: 65 });
  });

  it('offers to generate the CV without changes when the evaluation suggested none', () => {
    selectAnalysis({ suggestions: [] });
    openReview();

    expect(fixture.nativeElement.textContent).toContain('No changes suggested');
    const button = buttonFor('Generate improved CV');
    expect(button.disabled).toBe(false);

    button.click();
    const request = http.expectOne('/api/analyses/a1/apply');
    expect(request.request.body).toEqual({ approvedSuggestionIds: [] });
    request.flush({
      ...detailResponse({ suggestions: [] }),
      stage: 'REWRITING',
      progress: 65,
    });
  });

  it('saves an inline title edit on Enter', () => {
    selectAnalysis();

    host.detail()?.startEdit(host.detail()?.detail() ?? detailResponse());
    fixture.detectChanges();

    const input = fixture.nativeElement.querySelector('input[type="text"]') as HTMLInputElement;
    expect(input).toBeTruthy();

    input.value = 'Interview at Globex';
    input.dispatchEvent(new Event('input'));
    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    fixture.detectChanges();

    const request = http.expectOne('/api/analyses/a1');
    expect(request.request.method).toBe('PATCH');
    expect(request.request.body).toEqual({ title: 'Interview at Globex' });
    request.flush({ ...detailResponse(), title: 'Interview at Globex' });
  });

  it('cancels the inline title edit on Escape without a request', () => {
    selectAnalysis();

    host.detail()?.startEdit(detailResponse());
    fixture.detectChanges();

    const input = fixture.nativeElement.querySelector('input[type="text"]') as HTMLInputElement;
    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('input[type="text"]')).toBeNull();
    http.expectNone('/api/analyses/a1');
  });

  it('edits the role description inline and saves through PATCH', () => {
    selectAnalysis();

    const edit = fixture.nativeElement.querySelector(
      'button[aria-label="Edit role description"]',
    ) as HTMLButtonElement;
    expect(edit).toBeTruthy();
    edit.click();
    fixture.detectChanges();

    const textarea = fixture.nativeElement.querySelector('textarea') as HTMLTextAreaElement;
    expect(textarea).toBeTruthy();
    textarea.value = 'My own summary.';
    fixture.detectChanges();

    buttonFor('Save').click();
    fixture.detectChanges();

    const request = http.expectOne('/api/analyses/a1');
    expect(request.request.method).toBe('PATCH');
    expect(request.request.body).toEqual({ description: 'My own summary.' });
    request.flush(detailResponse({ shortDescription: 'My own summary.' }));
  });

  it('cancels the description edit without a request', () => {
    selectAnalysis();

    const edit = fixture.nativeElement.querySelector(
      'button[aria-label="Edit role description"]',
    ) as HTMLButtonElement;
    edit.click();
    fixture.detectChanges();

    buttonFor('Cancel').click();
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('textarea')).toBeNull();
    http.expectNone('/api/analyses/a1');
  });

  it('toggles the applied marker from the header switch', () => {
    selectAnalysis();

    const sw = fixture.nativeElement.querySelector('[role="switch"]') as HTMLButtonElement;
    expect(sw).toBeTruthy();
    expect(sw.getAttribute('aria-checked')).toBe('false');

    sw.click();
    fixture.detectChanges();

    const request = http.expectOne('/api/analyses/a1');
    expect(request.request.method).toBe('PATCH');
    expect(request.request.body).toEqual({ applied: true });
    request.flush(detailResponse({ appliedAt: todayIso() }));
    fixture.detectChanges();

    expect(sw.getAttribute('aria-checked')).toBe('true');
  });

  it('shows a visible rename button that opens the inline editor', () => {
    selectAnalysis();

    const rename = fixture.nativeElement.querySelector(
      'button[aria-label="Rename analysis"]',
    ) as HTMLButtonElement;
    expect(rename).toBeTruthy();

    rename.click();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('input[type="text"]')).toBeTruthy();
  });

  it('shows a retry button with friendly text for a failed analysis', () => {
    selectAnalysis({ stage: 'FAILED', errorCode: 'LLM_INVALID_OUTPUT', errorMessage: 'bad json' });

    const button = buttonFor('Retry');
    button.click();
    http.expectOne('/api/analyses/a1/retry').flush({ ...detailResponse(), stage: 'EVALUATING' });
    http.expectOne('/api/analyses/a1').flush(detailResponse({ stage: 'EVALUATING' }));
  });

  it('cancels a working analysis from the detail view', () => {
    selectAnalysis({ stage: 'EVALUATING', score: null });

    const button = buttonFor('Cancel analysis');
    button.click();
    http.expectOne('/api/analyses/a1/cancel').flush({ ...detailResponse(), stage: 'CANCELLED' });
    http.expectOne('/api/analyses/a1').flush(detailResponse({ stage: 'CANCELLED' }));

    expect(host.detail()?.detail()?.stage).toBe('CANCELLED');
  });

  it('shows the posting link and re-runs the analysis from "Check again"', () => {
    selectAnalysis({ sourceUrl: 'https://example.com/job' });

    const link = fixture.nativeElement.querySelector(
      'a[href="https://example.com/job"]',
    ) as HTMLAnchorElement;
    expect(link).toBeTruthy();
    expect(link.target).toBe('_blank');

    buttonFor('Check again').click();
    http
      .expectOne('/api/analyses/a1/rerun')
      .flush({ ...detailResponse(), stage: 'QUEUED', progress: 0, score: null });
    http.expectOne('/api/analyses/a1').flush(detailResponse({ stage: 'QUEUED', progress: 0 }));

    expect(host.detail()?.detail()?.stage).toBe('QUEUED');
  });

  it('hides the link and "Check again" for a pasted analysis', () => {
    selectAnalysis();

    expect(fixture.nativeElement.querySelector('a[href^="http"]')).toBeNull();
    expect(fixture.nativeElement.textContent).not.toContain('Check again');
  });

  it('opens on the match step and lets the user open the review step', () => {
    selectAnalysis();

    // AWAITING_REVIEW opens on Match (no auto-jump to review); review is a click away.
    expect(fixture.nativeElement.textContent).toContain('Match score');
    expect(fixture.nativeElement.textContent).not.toContain('Apply selected changes');

    stepButton(1).click();
    fixture.detectChanges();
    expect(buttonFor('Apply selected changes')).toBeTruthy();

    stepButton(0).click();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Match score');
    expect(fixture.nativeElement.textContent).not.toContain('Apply selected changes');
  });

  it('re-opens finished steps read-only once completed', () => {
    selectAnalysis({
      stage: 'COMPLETED',
      progress: 100,
      resultUrl: '/api/analyses/a1/result',
      appliedChanges: [
        { section: 'Skills', before: 'Docker', after: 'Docker, Kubernetes', reason: 'keyword' },
      ],
    });

    // Defaults to the improved CV step.
    expect(fixture.nativeElement.querySelector('a[download]')).toBeTruthy();

    stepButton(0).click();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Match score');

    stepButton(1).click();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Suggested changes');
    // Finished steps are read-only: no approval controls.
    expect(fixture.nativeElement.textContent).not.toContain('Apply selected changes');
  });
});
