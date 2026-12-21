import { useEffect, useState } from 'react';
import { EnterpriseShell } from './components/EnterpriseShell';
import type { ScreenKey } from './data/demoData';
import { AdminScreen } from './screens/AdminScreen';
import { CourseWorkspaceScreen } from './screens/CourseWorkspaceScreen';
import { FacultyScreen } from './screens/FacultyScreen';
import { LoginScreen } from './screens/LoginScreen';
import { StudentScreen } from './screens/StudentScreen';

function getScreenFromUrl(): ScreenKey {
  const param = new URLSearchParams(window.location.search).get('screen');
  if (
    param === 'login' ||
    param === 'admin' ||
    param === 'faculty' ||
    param === 'student' ||
    param === 'workspace'
  ) {
    return param;
  }
  return 'login';
}

export default function App() {
  const [screen, setScreen] = useState<ScreenKey>(() => getScreenFromUrl());

  useEffect(() => {
    const url = new URL(window.location.href);
    url.searchParams.set('screen', screen);
    window.history.replaceState({}, '', url.toString());
  }, [screen]);

  if (screen === 'login') {
    return <LoginScreen onNavigate={setScreen} />;
  }

  return (
    <EnterpriseShell activeScreen={screen} onSelectScreen={setScreen}>
      {screen === 'admin' ? (
        <AdminScreen />
      ) : screen === 'faculty' ? (
        <FacultyScreen />
      ) : screen === 'student' ? (
        <StudentScreen onNavigate={setScreen} />
      ) : (
        <CourseWorkspaceScreen />
      )}
    </EnterpriseShell>
  );
}