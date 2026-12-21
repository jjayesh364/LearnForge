export type ScreenKey = 'login' | 'admin' | 'faculty' | 'student' | 'workspace';

export interface AccountRow {
  id: string;
  name: string;
  email: string;
  role: 'ADMIN' | 'FACULTY' | 'STUDENT';
  status: 'ACTIVE' | 'INVITED' | 'LOCKED_INTEGRITY';
  courses: string;
  mfaOrToken: string;
  updatedAt: string;
}

export interface DeptMetric {
  dept: string;
  enrolled: number;
  passedRate: number;
  activeRuns: number;
}

export interface AiModerationItem {
  id: string;
  course: string;
  chapter: string;
  confidence: string;
  question: string;
  status: 'UNVERIFIED_DRAFT' | 'APPROVED' | 'RETURNED';
}

export const ACCOUNTS: AccountRow[] = [
  {
    id: 'U-9012',
    name: 'Dr. Kavita Iyer',
    email: 'k.iyer@university.edu',
    role: 'FACULTY',
    status: 'ACTIVE',
    courses: 'CS-301, CS-202',
    mfaOrToken: 'Password Rotated',
    updatedAt: '2026-12-03 19:42',
  },
  {
    id: 'U-9018',
    name: 'Prof. Arvind Menon',
    email: 'a.menon@university.edu',
    role: 'FACULTY',
    status: 'ACTIVE',
    courses: 'CS-304',
    mfaOrToken: 'Password Rotated',
    updatedAt: '2026-12-03 18:15',
  },
  {
    id: 'U-4102',
    name: 'Ananya Sharma',
    email: 'a.sharma@student.university.edu',
    role: 'STUDENT',
    status: 'ACTIVE',
    courses: 'CS-301, CS-304, CS-202',
    mfaOrToken: 'Active Session',
    updatedAt: '2026-12-04 00:50',
  },
  {
    id: 'U-4119',
    name: 'Rohan Deshmukh',
    email: 'r.deshmukh@student.university.edu',
    role: 'STUDENT',
    status: 'INVITED',
    courses: 'CS-301, CS-202',
    mfaOrToken: 'Token Expires 24h',
    updatedAt: '2026-12-02 14:11',
  },
  {
    id: 'U-4088',
    name: 'Meera Nair',
    email: 'm.nair@student.university.edu',
    role: 'STUDENT',
    status: 'LOCKED_INTEGRITY',
    courses: 'CS-301',
    mfaOrToken: 'Sessions Revoked',
    updatedAt: '2026-12-01 22:09',
  },
];

export const DEPT_METRICS: DeptMetric[] = [
  { dept: 'CS-301 Algorithms', enrolled: 142, passedRate: 84, activeRuns: 38 },
  { dept: 'CS-304 Databases', enrolled: 128, passedRate: 79, activeRuns: 24 },
  { dept: 'CS-202 OOP Java', enrolled: 165, passedRate: 91, activeRuns: 46 },
  { dept: 'CS-401 Systems', enrolled: 98, passedRate: 76, activeRuns: 19 },
];

export const AI_MODERATION_QUEUE: AiModerationItem[] = [
  {
    id: 'MOD-401',
    course: 'CS-301',
    chapter: 'Ch 3 · AVL Trees',
    confidence: 'Draft · Requires Sign-off',
    question:
      'Which sequence of keys inserted into an empty AVL tree triggers a Left-Right (LR) double rotation on the root node?',
    status: 'UNVERIFIED_DRAFT',
  },
  {
    id: 'MOD-402',
    course: 'CS-304',
    chapter: 'Ch 4 · Transactions',
    confidence: 'Draft · Requires Sign-off',
    question:
      'Identify whether Strict Two-Phase Locking (2PL) prevents cascading aborts without sacrificing recoverability.',
    status: 'UNVERIFIED_DRAFT',
  },
  {
    id: 'MOD-397',
    course: 'CS-202',
    chapter: 'Ch 2 · Collections',
    confidence: 'Verified by Dr. Iyer',
    question:
      'Why must equals() and hashCode() remain consistent for keys inserted into HashMap<K, V>?',
    status: 'APPROVED',
  },
];

export const CHAPTER_NODES = [
  { id: 1, title: 'Ch 1 · Complexity & Recurrences', quiz: '92%', code: '100/100', status: 'COMPLETED' as const },
  { id: 2, title: 'Ch 2 · Stacks & Amortized Queues', quiz: '85%', code: '90/100', status: 'COMPLETED' as const },
  { id: 3, title: 'Ch 3 · Balanced AVL Trees', quiz: '88%', code: 'Pending', status: 'ACTIVE' as const },
  { id: 4, title: 'Ch 4 · Binary Heaps & Priority', quiz: 'Locked', code: 'Locked', status: 'LOCKED' as const },
  { id: 5, title: 'Ch 5 · Shortest Paths & DAGs', quiz: 'Locked', code: 'Locked', status: 'LOCKED' as const },
];

export const JAVA_EDITOR_SAMPLE = `import java.util.*;

public class Main {
    static int[] tree = new int[1024];

    public static void main(String[] args) {
        Scanner in = new Scanner(System.in);
        if (!in.hasNextInt()) return;
        int n = in.nextInt();
        List<Integer> keys = new ArrayList<>(n);
        for (int i = 0; i < n; i++) keys.add(in.nextInt());
        System.out.println(solvePreorder(keys));
    }

    static String solvePreorder(List<Integer> keys) {
        // Implement balanced AVL insertion & preorder serialization
        Collections.sort(keys);
        return keys.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(" "));
    }
}`;