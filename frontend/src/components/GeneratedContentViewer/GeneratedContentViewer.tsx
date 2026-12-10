import React, { useMemo, useState } from 'react';
import classNames from 'classnames';
import {
  BookOpen,
  ChevronDown,
  ChevronsDownUp,
  ChevronsUpDown,
  ClipboardList,
  Clock,
  GraduationCap,
  Layers,
  Library,
  ListChecks,
  Search,
  Tag,
  Target,
} from 'lucide-react';

interface SyllabusModule {
  title?: string;
  weightagePercent?: number;
  topics?: unknown[];
  learningObjectives?: unknown[];
  objectives?: unknown[];          // backward compat with old LLM output
  summary?: string;
  keyTerms?: unknown[];
  difficulty?: string;
  estimatedHours?: number;
  suggestedResources?: unknown[];
  suggestedStudyContent?: unknown[]; // backward compat with old LLM output
}

interface SyllabusJson {
  courseTitle?: string;
  overview?: string;
  prerequisites?: unknown[];
  modules?: SyllabusModule[];
  // Legacy top-level keys kept for backward compat rendering
  topics?: unknown[];
  objectives?: unknown[];
  summaries?: unknown[];
  suggestedStudyContent?: unknown[];
}

/** Module data normalised for rendering. */
interface ModuleView {
  title: string;
  topics: string[];
  objectives: string[];
  resources: string[];
  keyTerms: string[];
  summary: string;
  difficulty: string;
  hours: number;
  weightage: number;
}

const MODULE_COLORS = [
  'bg-blue-500',
  'bg-indigo-500',
  'bg-violet-500',
  'bg-fuchsia-500',
  'bg-rose-500',
  'bg-amber-500',
  'bg-emerald-500',
  'bg-teal-500',
  'bg-sky-500',
  'bg-slate-500',
];

function normalizeToString(val: unknown): string {
  if (typeof val === 'string') return val;
  if (typeof val === 'number' || typeof val === 'boolean') return String(val);
  if (Array.isArray(val)) return val.map(normalizeToString).join(', ');
  if (typeof val === 'object' && val !== null) {
    return Object.values(val).map(normalizeToString).join(': ');
  }
  return '';
}

function normalizeArray(items: unknown): string[] {
  if (items == null) return [];
  if (!Array.isArray(items)) {
    const single = normalizeToString(items);
    return single.trim() ? [single] : [];
  }
  return items.map(normalizeToString).filter((s) => s.trim().length > 0);
}

function toNumber(val: unknown): number {
  const n = typeof val === 'number' ? val : Number(val);
  return Number.isFinite(n) && n > 0 ? n : 0;
}

function tryParse(raw: string): SyllabusJson | null {
  try {
    const parsed = JSON.parse(raw);
    return parsed && typeof parsed === 'object' ? (parsed as SyllabusJson) : null;
  } catch {
    return null;
  }
}

function toModuleView(module: SyllabusModule, index: number): ModuleView {
  return {
    title: normalizeToString(module.title).trim() || `Module ${index + 1}`,
    topics: normalizeArray(module.topics),
    objectives: normalizeArray(module.learningObjectives ?? module.objectives),
    resources: normalizeArray(module.suggestedResources ?? module.suggestedStudyContent),
    keyTerms: normalizeArray(module.keyTerms),
    summary: normalizeToString(module.summary).trim(),
    difficulty: normalizeToString(module.difficulty).trim(),
    hours: toNumber(module.estimatedHours),
    weightage: toNumber(module.weightagePercent),
  };
}

function moduleMatches(module: ModuleView, query: string): boolean {
  if (!query) return true;
  const haystack = [module.title, module.summary, ...module.topics, ...module.objectives, ...module.keyTerms]
    .join('\n')
    .toLowerCase();
  return haystack.includes(query);
}

/** Wraps occurrences of `query` in a highlight mark. */
function Highlight({ text, query }: { text: string; query: string }) {
  if (!query) return <>{text}</>;
  const lower = text.toLowerCase();
  const parts: React.ReactNode[] = [];
  let pos = 0;
  let idx = lower.indexOf(query);
  while (idx !== -1) {
    if (idx > pos) parts.push(text.slice(pos, idx));
    parts.push(
      <mark key={idx} className="bg-yellow-200/80 text-gray-900 rounded px-0.5">
        {text.slice(idx, idx + query.length)}
      </mark>
    );
    pos = idx + query.length;
    idx = lower.indexOf(query, pos);
  }
  if (pos < text.length) parts.push(text.slice(pos));
  return <>{parts}</>;
}

function difficultyClass(difficulty: string): string {
  const d = difficulty.toLowerCase();
  if (d.startsWith('intro') || d.startsWith('begin') || d.startsWith('basic')) {
    return 'bg-emerald-50 text-emerald-700 border-emerald-200';
  }
  if (d.startsWith('adv')) return 'bg-rose-50 text-rose-700 border-rose-200';
  return 'bg-amber-50 text-amber-700 border-amber-200';
}

function SectionLabel({ icon: Icon, children }: { icon: React.ElementType; children: React.ReactNode }) {
  return (
    <p className="text-[11px] font-bold text-gray-500 uppercase tracking-wider mb-2 flex items-center gap-1.5">
      <Icon className="w-3.5 h-3.5" />
      {children}
    </p>
  );
}

function BulletList({ items, color, query }: { items: string[]; color: string; query: string }) {
  return (
    <ul className="space-y-1.5">
      {items.map((text, i) => (
        <li key={i} className="flex items-start gap-2 text-sm text-gray-700 leading-relaxed">
          <span className={classNames('w-1.5 h-1.5 rounded-full mt-2 shrink-0', color)} />
          <span>
            <Highlight text={text} query={query} />
          </span>
        </li>
      ))}
    </ul>
  );
}

function StatPill({ icon: Icon, label }: { icon: React.ElementType; label: string }) {
  return (
    <span className="inline-flex items-center gap-1.5 text-xs font-medium text-gray-600 bg-white border border-gray-200 rounded-full px-2.5 py-1">
      <Icon className="w-3.5 h-3.5 text-gray-400" />
      {label}
    </span>
  );
}

function ModuleCard({
  module,
  index,
  open,
  onToggle,
  query,
}: {
  module: ModuleView;
  index: number;
  open: boolean;
  onToggle: () => void;
  query: string;
}) {
  const color = MODULE_COLORS[index % MODULE_COLORS.length];

  return (
    <div
      className={classNames(
        'rounded-xl border bg-white shadow-sm overflow-hidden transition-shadow',
        open ? 'border-gray-300 shadow-md' : 'border-gray-200 hover:shadow-md'
      )}
    >
      <button
        onClick={onToggle}
        aria-expanded={open}
        className="w-full flex items-start gap-3 px-4 py-3.5 hover:bg-gray-50/80 transition-colors text-left"
      >
        <div className={classNames('w-8 h-8 rounded-lg flex items-center justify-center shrink-0 text-white', color)}>
          <span className="text-sm font-bold">{index + 1}</span>
        </div>
        <div className="flex-1 min-w-0">
          <p className="font-semibold text-gray-800 text-sm md:text-base leading-snug break-words">
            <Highlight text={module.title} query={query} />
          </p>
          {!open && module.summary && (
            <p className="text-xs text-gray-500 mt-0.5 line-clamp-1">{module.summary}</p>
          )}
          <div className="flex flex-wrap items-center gap-1.5 mt-1.5">
            {module.topics.length > 0 && (
              <span className="text-[11px] text-gray-500">
                {module.topics.length} topic{module.topics.length === 1 ? '' : 's'}
              </span>
            )}
            {module.hours > 0 && <span className="text-[11px] text-gray-500">· {module.hours} h</span>}
            {module.difficulty && (
              <span
                className={classNames(
                  'text-[10px] font-semibold uppercase tracking-wide border px-1.5 py-0.5 rounded',
                  difficultyClass(module.difficulty)
                )}
              >
                {module.difficulty}
              </span>
            )}
          </div>
        </div>
        {module.weightage > 0 && (
          <span className="text-[11px] font-semibold text-indigo-600 bg-indigo-50 border border-indigo-100 px-2 py-0.5 rounded-full shrink-0 mt-1">
            {module.weightage}%
          </span>
        )}
        <ChevronDown
          className={classNames('w-4 h-4 text-gray-400 shrink-0 mt-1.5 transition-transform', open && 'rotate-180')}
        />
      </button>

      {open && (
        <div className="px-4 md:px-5 pb-5 pt-3 space-y-5 border-t border-gray-100">
          {module.summary && <p className="text-sm text-gray-700 leading-relaxed whitespace-pre-line">{module.summary}</p>}

          <div className="grid gap-5 md:grid-cols-2">
            {module.topics.length > 0 && (
              <div>
                <SectionLabel icon={BookOpen}>Topics covered</SectionLabel>
                <ol className="space-y-1.5">
                  {module.topics.map((topic, i) => (
                    <li key={i} className="flex items-start gap-2 text-sm text-gray-700 leading-relaxed">
                      <span className="text-[11px] font-semibold text-gray-400 w-5 text-right shrink-0 mt-0.5">
                        {index + 1}.{i + 1}
                      </span>
                      <span>
                        <Highlight text={topic} query={query} />
                      </span>
                    </li>
                  ))}
                </ol>
              </div>
            )}

            {module.objectives.length > 0 && (
              <div>
                <SectionLabel icon={Target}>Learning objectives</SectionLabel>
                <BulletList items={module.objectives} color="bg-emerald-500" query={query} />
              </div>
            )}
          </div>

          {module.keyTerms.length > 0 && (
            <div>
              <SectionLabel icon={Tag}>Key terms</SectionLabel>
              <div className="flex flex-wrap gap-1.5">
                {module.keyTerms.map((term, i) => (
                  <span key={i} className="text-xs text-blue-700 bg-blue-50 border border-blue-100 rounded-md px-2 py-0.5">
                    <Highlight text={term} query={query} />
                  </span>
                ))}
              </div>
            </div>
          )}

          {module.resources.length > 0 && (
            <div>
              <SectionLabel icon={Library}>Suggested resources</SectionLabel>
              <BulletList items={module.resources} color="bg-amber-500" query={query} />
            </div>
          )}
        </div>
      )}
    </div>
  );
}

/** Stacked bar showing each module's share of the course. */
function WeightageBar({ modules }: { modules: ModuleView[] }) {
  if (!modules.some((m) => m.weightage > 0)) return null;
  return (
    <div>
      <div className="flex h-2 w-full overflow-hidden rounded-full bg-gray-100">
        {modules.map((m, i) =>
          m.weightage > 0 ? (
            <div
              key={i}
              title={`${m.title}: ${m.weightage}%`}
              className={classNames('h-full', MODULE_COLORS[i % MODULE_COLORS.length])}
              style={{ width: `${m.weightage}%` }}
            />
          ) : null
        )}
      </div>
      <p className="text-[11px] text-gray-400 mt-1">Weightage by module (hover for details)</p>
    </div>
  );
}

function LegacyList({ label, icon, items, color }: { label: string; icon: React.ElementType; items: string[]; color: string }) {
  if (items.length === 0) return null;
  return (
    <div className="rounded-xl border border-gray-200/80 bg-white/80 p-4">
      <SectionLabel icon={icon}>{label}</SectionLabel>
      <BulletList items={items} color={color} query="" />
    </div>
  );
}

interface Props {
  contentJson: string;
}

const GeneratedContentViewer: React.FC<Props> = ({ contentJson }) => {
  const data = useMemo(() => tryParse(contentJson), [contentJson]);
  const modules = useMemo(() => (data?.modules ?? []).map(toModuleView), [data]);
  const [openSet, setOpenSet] = useState<Set<number>>(() => new Set([0]));
  const [rawQuery, setRawQuery] = useState('');
  const query = rawQuery.trim().toLowerCase();

  if (!data) {
    return (
      <pre className="whitespace-pre-wrap text-xs text-gray-600 leading-relaxed bg-gray-50 rounded-xl p-4 overflow-auto max-h-80">
        {contentJson}
      </pre>
    );
  }

  const courseTitle = normalizeToString(data.courseTitle).trim();
  const overview = normalizeToString(data.overview).trim();
  const prerequisites = normalizeArray(data.prerequisites);
  const legacyTopics = normalizeArray(data.topics);
  const legacyObjectives = normalizeArray(data.objectives);
  const legacySummaries = normalizeArray(data.summaries);
  const legacyStudy = normalizeArray(data.suggestedStudyContent);

  const hasAnyContent =
    modules.length > 0 ||
    legacyTopics.length > 0 ||
    legacyObjectives.length > 0 ||
    legacySummaries.length > 0 ||
    legacyStudy.length > 0;

  if (!hasAnyContent) {
    return (
      <div className="flex flex-col items-center justify-center py-6 text-gray-500 bg-gray-50/80 rounded-xl border border-gray-100">
        <ClipboardList className="w-8 h-8 mb-2 opacity-50 text-gray-400" />
        <p className="text-sm font-medium text-gray-700">No readable content found</p>
        <p className="text-xs mt-1 text-center max-w-sm text-gray-500">
          The AI couldn't extract any structured information from the provided syllabus. It may be an image-only PDF,
          scanned document, or contain unreadable text.
        </p>
      </div>
    );
  }

  if (modules.length === 0) {
    return (
      <div className="space-y-3">
        <LegacyList label="Topics covered" icon={BookOpen} items={legacyTopics} color="bg-blue-500" />
        <LegacyList label="Learning objectives" icon={Target} items={legacyObjectives} color="bg-emerald-500" />
        <LegacyList label="Summary" icon={ClipboardList} items={legacySummaries} color="bg-purple-500" />
        <LegacyList label="Suggested study content" icon={ListChecks} items={legacyStudy} color="bg-amber-500" />
      </div>
    );
  }

  const totalTopics = modules.reduce((n, m) => n + m.topics.length, 0);
  const totalHours = modules.reduce((n, m) => n + m.hours, 0);
  const visible = modules.map((m, i) => ({ m, i })).filter(({ m }) => moduleMatches(m, query));
  const allOpen = visible.length > 0 && visible.every(({ i }) => openSet.has(i));

  const toggle = (i: number) =>
    setOpenSet((prev) => {
      const next = new Set(prev);
      if (next.has(i)) next.delete(i);
      else next.add(i);
      return next;
    });
  const setAll = (open: boolean) => setOpenSet(open ? new Set(modules.map((_, i) => i)) : new Set());

  return (
    <div className="space-y-4">
      {/* Course overview */}
      <div className="rounded-xl border border-gray-200 bg-gradient-to-br from-slate-50 to-blue-50/60 p-4 space-y-3">
        {courseTitle && (
          <h4 className="text-base md:text-lg font-bold text-gray-800 flex items-center gap-2">
            <GraduationCap className="w-5 h-5 text-blue-600 shrink-0" />
            {courseTitle}
          </h4>
        )}
        {overview && <p className="text-sm text-gray-700 leading-relaxed">{overview}</p>}
        <div className="flex flex-wrap gap-2">
          <StatPill icon={Layers} label={`${modules.length} module${modules.length === 1 ? '' : 's'}`} />
          <StatPill icon={BookOpen} label={`${totalTopics} topic${totalTopics === 1 ? '' : 's'}`} />
          {totalHours > 0 && <StatPill icon={Clock} label={`${totalHours} hours`} />}
        </div>
        {prerequisites.length > 0 && (
          <p className="text-xs text-gray-600">
            <span className="font-semibold text-gray-700">Prerequisites: </span>
            {prerequisites.join(' · ')}
          </p>
        )}
        <WeightageBar modules={modules} />
      </div>

      {/* Toolbar */}
      <div className="flex flex-col sm:flex-row gap-2 sm:items-center">
        <label className="relative flex-1">
          <Search className="w-4 h-4 text-gray-400 absolute left-3 top-1/2 -translate-y-1/2" />
          <input
            value={rawQuery}
            onChange={(e) => setRawQuery(e.target.value)}
            placeholder="Search topics, objectives or key terms"
            className="w-full rounded-lg border border-gray-200 bg-white pl-9 pr-3 py-2 text-sm focus:outline-none focus:ring-2 focus:ring-blue-200"
          />
        </label>
        <button
          onClick={() => setAll(!allOpen)}
          className="inline-flex items-center justify-center gap-1.5 rounded-lg border border-gray-200 bg-white px-3 py-2 text-xs font-semibold text-gray-600 hover:bg-gray-50"
        >
          {allOpen ? <ChevronsDownUp className="w-4 h-4" /> : <ChevronsUpDown className="w-4 h-4" />}
          {allOpen ? 'Collapse all' : 'Expand all'}
        </button>
      </div>

      {/* Modules */}
      {visible.length === 0 ? (
        <p className="text-sm text-gray-400 text-center py-4">No modules match "{rawQuery}".</p>
      ) : (
        <div className="space-y-2">
          {visible.map(({ m, i }) => (
            <ModuleCard
              key={i}
              module={m}
              index={i}
              open={openSet.has(i)}
              onToggle={() => toggle(i)}
              query={query}
            />
          ))}
        </div>
      )}
    </div>
  );
};

export default GeneratedContentViewer;
