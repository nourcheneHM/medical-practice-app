import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router-dom";
import { AuthProvider } from "../contexts/AuthContext";
import { HelpAssistant } from "../components/ai/HelpAssistant";
import { RichText } from "../components/ui";
import { setSession } from "../services/session";

function answer(body: unknown, status = 200) {
  return Promise.resolve(new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } }));
}

const ui = () => render(<MemoryRouter><AuthProvider><HelpAssistant /></AuthProvider></MemoryRouter>);

describe("help assistant (RAG) in the interface", () => {
  beforeEach(() => setSession(null));
  afterEach(() => vi.unstubAllGlobals());

  it("asks the backend and shows the answer with its guide sources and the planned marker", async () => {
    const fetchMock = vi.fn(() => answer({
      kind: "ANSWER", answer: "Use **Forgot your password** [1].", aiGenerated: true,
      sources: [{ id: "account.reset-your-password", title: "Reset your password", section: "Steps", status: "implemented", score: 0.71 },
        { id: "booking.waiting-list", title: "Waiting list", section: "Join", status: "planned", score: 0.55 }],
    }));
    vi.stubGlobal("fetch", fetchMock);
    ui();
    await userEvent.click(screen.getByRole("button", { name: /open the help assistant/i }));
    await userEvent.type(screen.getByLabelText("Your question"), "How do I reset my password?{enter}");

    expect(await screen.findByText("Forgot your password")).toBeTruthy();
    expect(screen.getByText("From the guide")).toBeTruthy();
    expect(screen.getByText("AI-generated")).toBeTruthy();
    expect(screen.getByText("Reset your password")).toBeTruthy();
    expect(screen.getByText(/not built yet/)).toBeTruthy();
    const [url, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toMatch(/\/api\/assistant\/help$/);
    expect(JSON.parse(init.body as string)).toEqual({ question: "How do I reset my password?" });
    // A visitor (nobody logged in) sends no token.
    expect((init.headers as Record<string, string>).Authorization).toBeUndefined();
  });

  it("uses the dev test token of the role being played in mock mode", async () => {
    vi.stubEnv("VITE_DEV_TOKEN_DOCTOR", "doctor-test-token");
    setSession({ accessToken: "mock-u-doc-1", expiresIn: 900, user: { id: "u-doc-1", email: "d@x", firstName: "Salma", lastName: "Ben Ali", role: "DOCTOR" } });
    const fetchMock = vi.fn(() => answer({ kind: "NOT_COVERED", answer: "I could not find this in the application guide.", aiGenerated: false, sources: [] }));
    vi.stubGlobal("fetch", fetchMock);
    ui();
    await userEvent.click(screen.getByRole("button", { name: /open the help assistant/i }));
    await userEvent.type(screen.getByLabelText("Your question"), "What is the admin password?{enter}");
    expect(await screen.findByText("Not in the guide")).toBeTruthy();
    const init = (fetchMock.mock.calls[0] as unknown as [string, RequestInit])[1];
    expect((init.headers as Record<string, string>).Authorization).toBe("Bearer doctor-test-token");
    vi.unstubAllEnvs();
  });

  it("shows the emergency answer and a readable error when the backend is down", async () => {
    vi.stubGlobal("fetch", vi.fn()
      .mockImplementationOnce(() => answer({ kind: "EMERGENCY", answer: "Call the emergency services now (SAMU: 190 in Tunisia).", aiGenerated: false, sources: [] }))
      .mockImplementationOnce(() => Promise.reject(new TypeError("Failed to fetch"))));
    ui();
    await userEvent.click(screen.getByRole("button", { name: /open the help assistant/i }));
    await userEvent.type(screen.getByLabelText("Your question"), "I have chest pain{enter}");
    expect(await screen.findByText("Emergency")).toBeTruthy();
    await userEvent.type(screen.getByLabelText("Your question"), "hello{enter}");
    await waitFor(() => expect(screen.getByText(/does not answer/)).toBeTruthy());
  });
});

describe("rendering of assistant text", () => {
  it("renders **bold** but never injects HTML", () => {
    const { container } = render(<RichText text={'Hello **world** <img src=x onerror="alert(1)">'} />);
    expect(container.querySelector("b")?.textContent).toBe("world");
    expect(container.querySelector("img")).toBeNull();
    expect(container.textContent).toContain("<img");
  });
});
