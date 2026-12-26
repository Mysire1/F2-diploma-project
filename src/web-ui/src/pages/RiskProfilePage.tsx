import { useState, type FormEvent } from 'react';
import { ErrorNotice, Loading, Notice, PageHead, ProgressBar } from '../components/ui';
import { describeError } from '../lib/api';
import { useSession } from '../lib/auth';
import { PROFILE_LABELS } from '../lib/labels';
import { ALLOWED_RATINGS } from '../lib/risk';
import type { RiskProfile, RiskProfileType, RiskQuestionnaire } from '../lib/types';
import { useLoad } from '../lib/useLoad';

const EXPLANATIONS: Record<RiskProfileType, string> = {
  CONSERVATIVE: 'Збереження коштів для вас важливіше за високу дохідність.',
  MODERATE: 'Ви готові до помірних коливань заради вищої дохідності.',
  AGGRESSIVE: 'Ви готові до значних втрат заради можливого вищого прибутку.',
};

export function RiskProfilePage() {
  const { api } = useSession();
  const questionnaire = useLoad(() => api.get<RiskQuestionnaire>('/api/v1/risk-questionnaire'), []);
  const [answers, setAnswers] = useState<Record<string, number>>({});
  const [result, setResult] = useState<RiskProfile | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const questions = questionnaire.data?.questions ?? [];
  const answered = questions.filter((q) => answers[q.id] !== undefined).length;

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      setResult(
        await api.request<RiskProfile>('PUT', '/api/v1/risk-profile', {
          body: { answers: questions.map((q) => answers[q.id]) },
        }),
      );
    } catch (e) {
      setError(describeError(e));
    } finally {
      setBusy(false);
    }
  };

  if (result) {
    return (
      <section>
        <PageHead title={`Ваш профіль: ${PROFILE_LABELS[result.profile].toLowerCase()}`} lead={EXPLANATIONS[result.profile]} />
        <Notice tone="accent">
          Вам підходять кампанії з рейтингом {ALLOWED_RATINGS[result.profile].join(', ')}. Сума балів: {result.score} з 15.
        </Notice>
        <div className="row">
          <a className="button" href="#/portfolio">
            Підібрати портфель
          </a>
          <a className="button secondary" href="#/campaigns">
            Переглянути кампанії
          </a>
        </div>
      </section>
    );
  }

  return (
    <section>
      <PageHead title="Профіль ризику" lead="Відповідайте так, як вчинили б насправді. Правильних відповідей немає." />
      <ErrorNotice message={questionnaire.error} />
      {!questionnaire.data && !questionnaire.error && <Loading />}
      {questionnaire.data && (
        <form onSubmit={submit}>
          <ProgressBar value={answered} max={questions.length} label="Заповнено відповідей" />
          {questions.map((q, index) => (
            <fieldset className="card" key={q.id}>
              <legend>
                {index + 1}. {q.text}
              </legend>
              {q.options.map((option) => (
                <label className="option" key={option.value}>
                  <input
                    type="radio"
                    name={q.id}
                    checked={answers[q.id] === option.value}
                    onChange={() => setAnswers({ ...answers, [q.id]: option.value })}
                  />
                  {option.text}
                </label>
              ))}
            </fieldset>
          ))}
          <ErrorNotice message={error} />
          <div className="row">
            <button disabled={busy || answered < questions.length}>Визначити профіль</button>
            <span className="muted">
              Відповіді: {answered} з {questions.length}
            </span>
          </div>
        </form>
      )}
    </section>
  );
}
