export type ScreenKey = 'login' | 'admin' | 'faculty' | 'student' | 'workspace';

export interface PathwayCourse {
  code: string;
  title: string;
  instructor: string;
  currentChapter: string;
  percentComplete: number;
  quizGate: 'PASSED' | 'DUE' | 'UPCOMING';
  codingGate: 'PASSED' | 'PENDING' | 'LOCKED';
  chapters: Array<'DONE' | 'ACTIVE' | 'LOCKED'>;
}

export interface LearningAiItem {
  id: string;
  course: string;
  chapter: string;
  question: string;
  options: string[];
  correctIdx: number;
  status: 'PENDING_FACULTY_REVIEW' | 'PUBLISHED' | 'HELD';
}

export const PATHWAY_COURSES: PathwayCourse[] = [
  {
    code: 'CS-301',
    title: 'Data Structures and Algorithms',
    instructor: 'Dr. Kavita Iyer',
    currentChapter: 'Chapter 3 · Balanced Search Trees',
    percentComplete: 64,
    quizGate: 'PASSED',
    codingGate: 'PENDING',
    chapters: ['DONE', 'DONE', 'ACTIVE', 'LOCKED', 'LOCKED'],
  },
  {
    code: 'CS-304',
    title: 'Database Management Systems',
    instructor: 'Prof. Arvind Menon',
    currentChapter: 'Chapter 4 · BCNF & Locking',
    percentComplete: 72,
    quizGate: 'DUE',
    codingGate: 'LOCKED',
    chapters: ['DONE', 'DONE', 'DONE', 'ACTIVE', 'LOCKED'],
  },
  {
    code: 'CS-202',
    title: 'Object-Oriented Programming',
    instructor: 'Dr. Kavita Iyer',
    currentChapter: 'Chapter 5 · Concurrency & Pools',
    percentComplete: 92,
    quizGate: 'PASSED',
    codingGate: 'PASSED',
    chapters: ['DONE', 'DONE', 'DONE', 'DONE', 'ACTIVE'],
  },
];

export const LEARNING_AI_QUEUE: LearningAiItem[] = [
  {
    id: 'GEN-104',
    course: 'CS-301',
    chapter: 'Ch 3 · Balanced Trees',
    question: 'Which rotation repairs an imbalance caused by inserting into the right subtree of a left child?',
    options: ['Left-Right (LR) Double Rotation', 'Single Right Rotation', 'Right-Left (RL) Rotation'],
    correctIdx: 0,
    status: 'PENDING_FACULTY_REVIEW',
  },
  {
    id: 'GEN-109',
    course: 'CS-304',
    chapter: 'Ch 4 · Normalization',
    question: 'When is a relation in Boyce-Codd Normal Form (BCNF) guaranteed to preserve dependencies?',
    options: [
      'Not always — BCNF prioritizes redundancy elimination over dependency preservation',
      'Always when all keys are composite',
      'Whenever 2NF holds cleanly',
    ],
    correctIdx: 0,
    status: 'PENDING_FACULTY_REVIEW',
  },
];

export const WORKSPACE_CHAPTERS = [
  { num: 1, label: 'Asymptotics', status: 'DONE' as const, quiz: '92%', code: '100/100' },
  { num: 2, label: 'Stacks & Queues', status: 'DONE' as const, quiz: '85%', code: '90/100' },
  { num: 3, label: 'AVL Trees', status: 'ACTIVE' as const, quiz: '88% ✓', code: 'Pending' },
  { num: 4, label: 'Binary Heaps', status: 'LOCKED' as const, quiz: 'Locked', code: 'Locked' },
  { num: 5, label: 'Graph Paths', status: 'LOCKED' as const, quiz: 'Locked', code: 'Locked' },
];

export const STUDIO_JAVA_CODE = `import java.util.*;

public class Main {
    static class Node {
        int val, h = 1;
        Node left, right;
        Node(int v) { val = v; }
    }

    static int h(Node n) { return n == null ? 0 : n.h; }

    static Node rotateRight(Node y) {
        Node x = y.left, t2 = x.right;
        x.right = y; y.left = t2;
        y.h = Math.max(h(y.left), h(y.right)) + 1;
        x.h = Math.max(h(x.left), h(x.right)) + 1;
        return x;
    }

    static Node rotateLeft(Node x) {
        Node y = x.right, t2 = y.left;
        y.left = x; x.right = t2;
        x.h = Math.max(h(x.left), h(x.right)) + 1;
        y.h = Math.max(h(y.left), h(y.right)) + 1;
        return y;
    }

    static Node insert(Node n, int k) {
        if (n == null) return new Node(k);
        if (k < n.val) n.left = insert(n.left, k);
        else if (k > n.val) n.right = insert(n.right, k);
        else return n;
        n.h = 1 + Math.max(h(n.left), h(n.right));
        int bf = h(n.left) - h(n.right);
        if (bf > 1 && k < n.left.val) return rotateRight(n);
        if (bf < -1 && k > n.right.val) return rotateLeft(n);
        if (bf > 1 && k > n.left.val) { n.left = rotateLeft(n.left); return rotateRight(n); }
        if (bf < -1 && k < n.right.val) { n.right = rotateRight(n.right); return rotateLeft(n); }
        return n;
    }

    public static void main(String[] args) {
        Scanner sc = new Scanner(System.in);
        if (!sc.hasNextInt()) return;
        int count = sc.nextInt();
        Node root = null;
        for (int i = 0; i < count; i++) root = insert(root, sc.nextInt());
        StringJoiner sj = new StringJoiner(" ");
        preorder(root, sj);
        System.out.println(sj);
    }

    static void preorder(Node n, StringJoiner sj) {
        if (n == null) return;
        sj.add(String.valueOf(n.val));
        preorder(n.left, sj);
        preorder(n.right, sj);
    }
}`;