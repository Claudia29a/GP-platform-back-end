#!/usr/bin/env bash
# User story nr 15 (ADR-016): puts the CareBridge observability workbook (a dashboard) on the Log Analytics workspace.
# Free: a workbook only stores its definition; the queries read the logs that are already there. Run again after
# changing observability/carebridge-workbook.json; it updates the same workbook.
set -euo pipefail

RG=rg-carebridge
WORKSPACE=$(az monitor log-analytics workspace list -g $RG --query "[0].id" -o tsv)
SUB=$(az account show --query id -o tsv)
# A fixed ID, so a second run updates the workbook instead of making a new one.
ID=6c0f4b52-2b1e-4d6a-9b0f-ca2eb21d9e15
BODY=$(python3 -c "
import json, sys
print(json.dumps({'location': 'swedencentral', 'kind': 'shared', 'properties': {
    'displayName': 'CareBridge observability', 'category': 'workbook', 'sourceId': sys.argv[1].lower(),
    'serializedData': json.dumps(json.load(open('observability/carebridge-workbook.json')))}}))" "$WORKSPACE")
az rest --method put --url "https://management.azure.com/subscriptions/$SUB/resourceGroups/$RG/providers/Microsoft.Insights/workbooks/$ID?api-version=2022-04-01" \
  --body "$BODY" --query "properties.displayName" -o tsv
echo "Open it in the Azure portal: Log Analytics workspace > Workbooks > CareBridge observability."
