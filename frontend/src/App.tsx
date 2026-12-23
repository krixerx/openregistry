import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Routes, Route, Link, NavLink, Navigate, useLocation } from 'react-router';
import { LogOut } from 'lucide-react';
import BrandMark from './components/BrandMark';
import OfficialBanner from './components/OfficialBanner';
import LanguageSwitcher from './components/LanguageSwitcher';
import SiteFooter from './components/SiteFooter';
import ServicesPage from './pages/ServicesPage';
import TasksPage from './pages/TasksPage';
import TaskDetailPage from './pages/TaskDetailPage';
import CompletedProcessPage from './pages/CompletedProcessPage';
import IncidentsPage from './pages/IncidentsPage';
import MyProcessesPage from './pages/MyProcessesPage';
import MyFilesPage from './pages/MyFilesPage';
import StatisticsPage from './pages/StatisticsPage';
import AssignmentPage from './pages/AssignmentPage';
import NotificationsPage from './pages/NotificationsPage';
import NotificationBell from './notifications/NotificationBell';
import PersonsPage from './pages/PersonsPage';
import StartCasePage from './pages/StartCasePage';
import { useAuth } from './auth/AuthProvider';
import { countMyCases } from './api/caseHistoryApi';
import { BACKOFFICE } from './portal';

/**
 * The portal shell. The citizen build serves anonymous visitors and applicants; the back-office
 * build serves staff (civil servants, statistics viewers, administrators). Staff who are also
 * applicants use the citizen portal as applicants; an account with no place in a portal gets a text.
 */
export default function App() {
  const { t } = useTranslation();
  const {
    authenticated,
    username,
    displayName,
    isCivilServant,
    isApplicant,
    canViewStatistics,
    canAdminister,
    login,
    register,
    logout,
  } = useAuth();
  const location = useLocation();
  const isStaff = isCivilServant || canViewStatistics || canAdminister;
  const wrongPortal = authenticated && (BACKOFFICE ? !isStaff : !isApplicant);

  // "My processes" count badge. Refetched whenever the path changes so the
  // number stays in sync with the page: starting a new case from /, opening
  // a task, or coming back to /my-processes all retrigger it. Silently
  // falls back to null on error (e.g. transient 401 during token refresh)
  // rather than blowing up the nav.
  const [myProcessCount, setMyProcessCount] = useState<number | null>(null);
  useEffect(() => {
    if (BACKOFFICE || !authenticated || !isApplicant || !username) {
      setMyProcessCount(null);
      return;
    }
    let cancelled = false;
    countMyCases()
      .then((count) => {
        if (!cancelled) setMyProcessCount(count);
      })
      .catch(() => {
        if (!cancelled) setMyProcessCount(null);
      });
    return () => {
      cancelled = true;
    };
  }, [authenticated, isApplicant, username, location.pathname]);

  // Scrolled state gives the floating header bar its shadow.
  const [scrolled, setScrolled] = useState(false);
  useEffect(() => {
    const onScroll = () => setScrolled(window.scrollY > 8);
    onScroll();
    window.addEventListener('scroll', onScroll, { passive: true });
    return () => window.removeEventListener('scroll', onScroll);
  }, []);

  const statisticsLink = canViewStatistics && (
    <NavLink to="/statistics">{t('app.nav.statistics')}</NavLink>
  );

  const assignmentLink = canAdminister && (
    <NavLink to="/assignment">{t('app.nav.assignment')}</NavLink>
  );

  const backofficeLinks = (
    <>
      {isCivilServant && (
        <>
          <NavLink to="/" end>
            {t('app.nav.tasks')}
          </NavLink>
          <NavLink to="/start">{t('app.nav.startCase')}</NavLink>
          <NavLink to="/persons">{t('app.nav.persons')}</NavLink>
          <NavLink to="/incidents">{t('app.nav.incidents')}</NavLink>
        </>
      )}
      {statisticsLink}
      {assignmentLink}
    </>
  );

  const navLinks =
    wrongPortal || (BACKOFFICE && !authenticated) ? null : BACKOFFICE ? (
      backofficeLinks
    ) : !authenticated ? (
      <NavLink to="/" end>
        {t('app.nav.services')}
      </NavLink>
    ) : (
      <>
        <NavLink to="/" end>
          {t('app.nav.services')}
        </NavLink>
        <NavLink to="/my-processes">
          {t('app.nav.myProcesses')}
          {myProcessCount !== null && <span className="nav-badge">{myProcessCount}</span>}
        </NavLink>
        <NavLink to="/my-files">{t('app.nav.myFiles')}</NavLink>
      </>
    );

  const staffHome = isCivilServant ? '/' : canViewStatistics ? '/statistics' : '/assignment';

  const routes = wrongPortal ? (
    <Route
      path="*"
      element={
        <p className="form-error">
          {t(BACKOFFICE ? 'app.portal.notStaff' : 'app.portal.notApplicant')}
        </p>
      }
    />
  ) : BACKOFFICE && !authenticated ? (
    <Route path="*" element={<p>{t('app.portal.signIn')}</p>} />
  ) : BACKOFFICE ? (
    <>
      {isCivilServant ? (
        <>
          <Route path="/" element={<TasksPage />} />
          <Route path="/incidents" element={<IncidentsPage />} />
          <Route path="/start" element={<StartCasePage />} />
          <Route path="/persons" element={<PersonsPage />} />
        </>
      ) : (
        <Route path="/" element={<Navigate to={staffHome} replace />} />
      )}
      {canViewStatistics && <Route path="/statistics" element={<StatisticsPage />} />}
      {canAdminister && <Route path="/assignment" element={<AssignmentPage />} />}
      <Route path="/tasks/:taskId" element={<TaskDetailPage />} />
      <Route path="/processes/:processInstanceId" element={<CompletedProcessPage />} />
      <Route path="*" element={<Navigate to="/" replace />} />
    </>
  ) : (
    <>
      <Route path="/" element={<ServicesPage />} />
      {authenticated && (
        <>
          <Route path="/my-processes" element={<MyProcessesPage />} />
          <Route path="/my-files" element={<MyFilesPage />} />
          <Route path="/notifications" element={<NotificationsPage />} />
          <Route path="/tasks/:taskId" element={<TaskDetailPage />} />
          <Route path="/processes/:processInstanceId" element={<CompletedProcessPage />} />
        </>
      )}
      <Route path="*" element={<Navigate to="/" replace />} />
    </>
  );

  return (
    <div className={`app ${BACKOFFICE ? 'app-backoffice' : 'app-public'}`}>
      <a className="skip-link" href="#main">
        {t('app.skipToContent')}
      </a>
      <OfficialBanner />
      <header className={`app-header${scrolled ? ' is-scrolled' : ''}`}>
        <div className="shell-wrap">
          <div className="app-bar">
            <Link to="/" className="brand">
              <BrandMark />
              <span className="brand-text">
                <span className="brand-name">{t('brand:name')}</span>
                <span className="brand-sub">
                  {BACKOFFICE ? t('app.roleBackOffice') : t('brand:sub')}
                </span>
              </span>
            </Link>
            <nav className="app-nav" aria-label={t('app.nav.label')}>
              {navLinks}
            </nav>
            <div className="app-bar-end">
              {!wrongPortal && <NotificationBell />}
              <LanguageSwitcher />
              {authenticated ? (
                <span className="app-user">
                  <span className="app-user-avatar" aria-hidden="true">
                    {(displayName || '?').slice(0, 1).toUpperCase()}
                  </span>
                  <span className="app-user-name">{displayName}</span>
                  <button
                    type="button"
                    className="icon-btn"
                    onClick={logout}
                    aria-label={t('app.auth.logOut')}
                    title={t('app.auth.logOut')}
                  >
                    <LogOut aria-hidden="true" />
                  </button>
                </span>
              ) : (
                <span className="app-user">
                  {!BACKOFFICE && (
                    <button type="button" className="btn btn-ghost app-register" onClick={register}>
                      {t('app.auth.register')}
                    </button>
                  )}
                  <button type="button" className="btn btn-primary" onClick={login}>
                    {t('app.auth.logIn')}
                  </button>
                </span>
              )}
            </div>
          </div>
          <nav className="app-nav app-nav-mobile" aria-label={t('app.nav.label')}>
            {navLinks}
          </nav>
        </div>
      </header>

      <main className="app-main" id="main">
        <Routes>{routes}</Routes>
      </main>
      <SiteFooter />
    </div>
  );
}
