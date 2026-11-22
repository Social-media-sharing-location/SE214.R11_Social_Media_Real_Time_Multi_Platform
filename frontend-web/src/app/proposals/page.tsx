import { notFound } from "next/navigation";
import { PlaceProposalForm } from "@/components/place-proposal-form";

export const metadata = { title: "Suggest a place · VibeSocial" };

export default function Page() {
  if (process.env.NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW !== "1") notFound();
  return <PlaceProposalForm />;
}
