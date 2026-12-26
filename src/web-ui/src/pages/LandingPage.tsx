import { useSession } from '../lib/auth';

const ROLES = [
  ['Інвестор', 'Визначає свій профіль ризику, обирає кампанії, купує і продає частки.'],
  ['Бізнес', 'Відкриває кампанію, отримує кошти траншами за виконані етапи, ділиться прибутком.'],
  ['Верифікатор', 'Перевіряє, що етап робіт справді виконано, і лише тоді дозволяє транш.'],
  ['Адміністратор', 'Модерує кампанії та вносить перевірені дані бізнесу для рейтингу.'],
];

export function LandingPage() {
  const { login } = useSession();
  return (
    <main className="landing">
      <div className="stack">
        <h1>Інвестиції в малий бізнес України</h1>
        <p className="lead">
          Гроші зберігаються на ескроу й надходять бізнесу частинами, коли підтверджено виконані роботи. Рейтинг кампанії
          враховує воєнні ризики регіону.
        </p>
        <div className="row">
          <button onClick={() => void login()}>Увійти</button>
          <span className="muted">Демонстраційний прототип, справжні гроші не використовуються.</span>
        </div>
      </div>
      <div className="grid">
        {ROLES.map(([title, text]) => (
          <div className="card" key={title}>
            <h3>{title}</h3>
            <p className="muted">{text}</p>
          </div>
        ))}
      </div>
    </main>
  );
}
